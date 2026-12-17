package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** R310. WHICH rivers the salmon run, and HOW FAR UP each of them the run reaches.
 *
 *  R310 is a sentence about drainage before it is a sentence about fish: "salmon come in from the sea and run up the
 *  RIVERS THAT DRAIN TO IT". The model already knows which rivers those are -- {@link Drainage} routes every land cell
 *  to an outlet and {@link RiverNetwork} says where the falls and the rapids are -- so this class is the one walk of
 *  that graph nobody had needed yet: from every river mouth that meets the sea, UPSTREAM, as far as a fish can get.
 *
 *  A run is built the way a fish would find it, not the way a mask would be painted:
 *
 *  <ol>
 *  <li>A MOUTH is a land cell carrying at least {@link #MOUTH_FLOW} of discharge whose own downstream cell is at or
 *      below sea level. A basin that ends in a closed depression has no such cell, so an endorheic river carries no
 *      run -- which is the correct answer and comes out of the graph rather than out of a special case.</li>
 *  <li>The water has to be COLD ENOUGH AND NOT FROZEN: warmer than {@link Freezing#MOVING_WATER}, because a fish
 *      cannot run a river that is ice, and cooler than {@link #WARMEST}, because a salmon is an animal of the cold and
 *      temperate coasts and a tropical delta full of them would be exactly the scattering R202 forbids.</li>
 *  <li>From the mouth the walk goes UP every tributary at once, while the tributary still carries {@link #HEAD_FLOW}
 *      -- below that it is a trickle down a hillside, not a river with gravel in it.</li>
 *  <li>A WATERFALL is a gate, not a wall. The mod builds its own falls (R240), and R310 says the fish leap at them and
 *      MOSTLY FAIL; so a {@link RiverNetwork.FallClass#SMALL} fall passes the run upstream, at the cost of the
 *      leaping, and a MEDIUM or LARGE one is the head of navigation -- see {@link #LEAP_LIMIT}, which is the number
 *      the whole reach turns on. That is why a run stops where it stops, and why the biggest falls on a planet are
 *      the ones with bears standing at them rather than the ones above them.</li>
 *  <li>The top of every branch the walk reaches is a HEADWATER: the gravel R310 sends them to, where they spawn and
 *      die.</li>
 *  </ol>
 *
 *  R310 WAS REVISED WHILE THIS WAS BEING WRITTEN and the revision matters: the run is no longer once a year. The
 *  drainage walk below is unchanged by that -- which rivers carry salmon is still "the rivers that drain to the sea"
 *  -- and what changed is HOW MANY are in them at a given moment: see {@link #strength}.
 *
 *  Everything here is pure and offline -- a model, a seed, no blocks and no level -- so the census tool measures the
 *  same rivers the game runs the fish up, rather than measuring a different thing that happens to agree. It is built
 *  once per planet and cached, because it is a whole-graph walk and a goal asks it of every fish.
 *
 *  Nothing in this class is read by the generator: it is a LAYER OVER a finished planet, so adding it changes no
 *  terrain and no fingerprint. */
public final class SalmonRuns {

    // ---------------------------------------------------------------- what makes a run river

    /** Discharge a river must carry at its mouth to be worth a run, on {@link Drainage#accumulation}'s own scale --
     *  where 5 is a seep, 20 a brook, 80 a stream and 400 a river ({@link Drainage#dischargeClass}). A run needs a
     *  channel a fish can be IN, so the bar is a stream. */
    public static final float MOUTH_FLOW=80;
    /** Discharge at which the walk stops going up: the top of the gravel, where the stream is still a stream and not
     *  yet a seep. This is where the fish spawn, so it decides where the headwaters are. */
    public static final float HEAD_FLOW=14;
    /** The warmest water a run will enter, on the model's own -1 to 1 temperature. Above this is the warm and tropical
     *  coast, which has rivers and has no salmon in them. */
    public static final double WARMEST=.20;
    /** The tallest fall the run gets past, in metres, and it is the number the whole reach turns on.
     *
     *  {@link RiverNetwork} classes a fall SMALL under 12 metres, MEDIUM to 28 and LARGE above that, and the first
     *  attempt at this put the limit at six -- half a SMALL fall -- on the reasoning that a real salmon leaps about
     *  three metres. The census said what that costs: on MEDIUM, 304 waterfalls stand on channels this rule calls
     *  rivers, and ONE HUNDRED AND FIFTY-FIVE of them sat immediately above where a run stopped. Every river in the
     *  world ended at its first fall, which is not R310 -- R310 sends the fish "until they reach the gravel of the
     *  headwaters".
     *
     *  So the limit is a SMALL fall, and the failure R310 asks for lives where it belongs: in the BEHAVIOUR. A fish at
     *  a fall leaps at it again and again and mostly falls back, and a player watching sees the pool below it packed;
     *  what the fish cannot do is pass a MEDIUM or LARGE one, and those are the heads of navigation -- the few really
     *  big falls on a planet, which are the ones worth walking to. */
    public static final int LEAP_LIMIT=11;
    /** Cells a run must be long to be counted as a river that carries one at all: a mouth with two cells above it is a
     *  creek, and calling it a run would flatter the census. */
    public static final int LEAST_REACH=3;

    /** What a cell is to the run. */
    public static final byte NONE=0,REACH=1,HEADWATER=2;

    // ---------------------------------------------------------------- how many, and when

    /** R310 was REVISED from play while this was being built, and the revision is the whole shape of the feature:
     *  "instead of the salmon coming in once a year just have them do it all the time... the run is NOT A SEASON AND
     *  NOT AN EVENT: at any time, on a river that drains to the sea, salmon are working their way up it". The first
     *  version of this class had an eight-day autumn window and it is gone; what is left is this pair of numbers.
     *
     *  {@link #THIN} is the share of a river's full complement that is running at the quietest time of year, and it is
     *  deliberately NOT zero -- "numbers rise and fall with the river's own size and season RATHER THAN SWITCHING ON
     *  AND OFF". A player who walks up a run river in March finds fish in it; they find a great many more in October. */
    public static final float THIN=.34F;
    /** The discharge at which a river carries its full complement, on {@link Drainage#accumulation}'s scale. A river
     *  at or over this is a big one and always carries some; a river at {@link #HEAD_FLOW} carries them thinly, which
     *  is the other half of the revised sentence. */
    public static final float FULL_FLOW=900;

    /** How many fish a cell's own river carries, 0 to 1, from its DISCHARGE alone -- the river's own size. */
    public static float riverShare(double accumulation) {
        if(accumulation<=HEAD_FLOW) return 0;
        return (float)Math.min(1,Math.sqrt((accumulation-HEAD_FLOW)/(FULL_FLOW-HEAD_FLOW)));
    }
    /** The season's share, {@link #THIN} at the quietest and 1 at the height of autumn. Soft, and never zero. */
    public static float seasonShare(long seasonTick) {return localShare(Year.phase(seasonTick));}
    /** The same share at a LOCAL phase (SN-6b: the run's autumn is the autumn where the river is, so the south's fish run in the north's spring). */
    public static float localShare(float localPhase) {return THIN+(1-THIN)*Year.autumn(localPhase);}
    /** How hard a cell is running right now: its river's size times the season, and never nothing on a river that
     *  runs at all. */
    public float strength(int cell,long seasonTick) {return strengthAt(cell,Year.phase(seasonTick));}
    /** The same at a LOCAL phase (SN-6b). */
    public float strengthAt(int cell,float localPhase) {
        if(state[cell]==NONE) return 0;
        return riverShare(model.drainage.accumulation(cell))*localShare(localPhase);
    }

    /** One river's run, as the census reports it. */
    public record Run(int mouth,int cells,int headwaters,int steps,double climb,double flow) {}

    private final PlanetModel model;
    private final byte[] state;
    /** The mouth each run cell belongs to, and how many cells up from it this one is. */
    private final int[] mouth,steps;
    private final List<Run> runs;

    public byte at(int cell) {return state[cell];}
    public boolean reaches(int cell) {return state[cell]!=NONE;}
    public boolean headwater(int cell) {return state[cell]==HEADWATER;}
    /** Which river's run this cell is on, or -1. Two fish in the same river answer the same number, which is what lets
     *  a run be an event in a PLACE rather than a condition of the weather. */
    public int mouth(int cell) {return mouth[cell];}
    /** How far up from the sea this cell is, in cells. */
    public int steps(int cell) {return steps[cell];}
    public List<Run> runs() {return runs;}

    // ---------------------------------------------------------------- the walk

    private SalmonRuns(PlanetModel model) {
        this.model=model;
        int count=model.grid.count;
        state=new byte[count];mouth=new int[count];steps=new int[count];
        java.util.Arrays.fill(mouth,-1);java.util.Arrays.fill(steps,-1);
        var drainage=model.drainage;
        int sea=model.config.seaLevel();
        // The reverse graph, in one pass and two arrays rather than a list per cell: head[c] is the first child of c
        // and next[k] the one after k. A per-cell ArrayList here is a million objects on VERY_LARGE.
        int[] head=new int[count],next=new int[count];
        java.util.Arrays.fill(head,-1);
        for(int c=0;c<count;c++) {
            int down=drainage.downstream(c);
            if(down>=0) {next[c]=head[down];head[down]=c;}
        }
        var found=new ArrayList<Run>();
        var stack=new int[Math.max(16,count/8)];
        for(int c=0;c<count;c++) {
            if(!mouthCell(c,sea)) continue;
            // Walk this river's tributaries. Depth first on an explicit stack: the deepest drainage chains on
            // VERY_LARGE are thousands of cells and a recursive walk overflows on them.
            int top=0,cells=0,heads=0,deepest=0;
            stack=push(stack,top++,c);
            state[c]=REACH;mouth[c]=c;steps[c]=0;
            double climb=0;
            while(top>0) {
                int here=stack[--top];
                cells++;
                deepest=Math.max(deepest,steps[here]);
                climb=Math.max(climb,model.height(here)-sea);
                boolean any=false;
                for(int child=head[here];child>=0;child=next[child]) {
                    if(state[child]!=NONE||!passable(child,here,sea)) continue;
                    state[child]=REACH;mouth[child]=c;steps[child]=steps[here]+1;
                    stack=push(stack,top++,child);
                    any=true;
                }
                // The top of a branch is the gravel. A cell with contributing tributaries that the run could not enter
                // is a head too -- that is a fish stopped by a fall, and it is where it spawns.
                if(!any) {state[here]=HEADWATER;heads++;}
            }
            if(cells<LEAST_REACH) {
                // Too short to be a river. Unmark it rather than leaving a two-cell creek in the census, walking the
                // same graph again because the alternative is remembering every cell of every rejected run.
                unmark(c,head,next);
                continue;
            }
            found.add(new Run(c,cells,heads,deepest,climb,drainage.accumulation(c)));
        }
        found.sort((a,b)->Integer.compare(b.cells(),a.cells()));
        runs=List.copyOf(found);
    }

    /** A land cell carrying a real river whose next step is the sea, in water a salmon can live in. */
    private boolean mouthCell(int cell,int sea) {
        if(model.height(cell)<=sea) return false;
        if(model.drainage.accumulation(cell)<MOUTH_FLOW) return false;
        int down=model.drainage.downstream(cell);
        if(down>=0&&model.height(down)>sea) return false;
        return runnableWater(cell);
    }
    /** Whether the run can get from {@code from} up into {@code cell}. */
    private boolean passable(int cell,int from,int sea) {
        if(model.height(cell)<=sea) return false;
        if(model.drainage.accumulation(cell)<HEAD_FLOW) return false;
        if(!runnableWater(cell)) return false;
        // The fall on the reach leaving this cell is the one the fish has to get up to reach it.
        var fall=model.rivers.waterfall(cell);
        return fall==null||fall.kind()==RiverNetwork.FallClass.SMALL&&fall.drop()<=LEAP_LIMIT;
    }
    /** Water a salmon can be in: not frozen over, not tropical. */
    private boolean runnableWater(int cell) {
        double t=model.temperature(cell);
        return t>Freezing.MOVING_WATER&&t<=WARMEST;
    }
    private void unmark(int from,int[] head,int[] next) {
        var stack=new ArrayList<Integer>();
        stack.add(from);
        while(!stack.isEmpty()) {
            int here=stack.remove(stack.size()-1);
            state[here]=NONE;mouth[here]=-1;steps[here]=-1;
            for(int child=head[here];child>=0;child=next[child]) if(mouth[child]==from) stack.add(child);
        }
    }
    private static int[] push(int[] stack,int at,int value) {
        if(at>=stack.length) stack=java.util.Arrays.copyOf(stack,stack.length*2);
        stack[at]=value;
        return stack;
    }

    // ---------------------------------------------------------------- reading it at a block

    public boolean reachesBlock(double blockX,double blockZ) {return reaches(model.grid.cellAt(blockX,blockZ));}
    public boolean headwaterBlock(double blockX,double blockZ) {return headwater(model.grid.cellAt(blockX,blockZ));}
    /** How far up the run a block is, 0 at the sea and 1 at the gravel, or -1 off a run. What a fish uses to know
     *  whether it has arrived, and what a bear uses to know that this is a good year's stretch of river. */
    public double progressAt(double blockX,double blockZ) {
        int cell=model.grid.cellAt(blockX,blockZ);
        if(state[cell]==NONE) return -1;
        int m=mouth[cell];
        for(var run:runs) if(run.mouth()==m) return run.steps()==0?1:Math.min(1,steps[cell]/(double)run.steps());
        return 0;
    }

    // ---------------------------------------------------------------- the cache

    /** The planet asked for last: a goal asks of one planet over and over, so the common case never takes the lock. */
    private static volatile java.lang.ref.WeakReference<SalmonRuns> last;
    public static SalmonRuns of(PlanetModel model) {
        var recent=last;var quick=recent==null?null:recent.get();
        if(quick!=null&&quick.model==model) return quick;
        var held=model.derived(SalmonRuns.class);
        if(held==null) synchronized(SalmonRuns.class) {
            held=model.derived(SalmonRuns.class);
            if(held==null) held=model.derive(SalmonRuns.class,new SalmonRuns(model));
        }
        last=new java.lang.ref.WeakReference<>(held);
        return held;
    }
}
