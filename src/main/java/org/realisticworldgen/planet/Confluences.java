package org.realisticworldgen.planet;

/** RIVER-GOLD 6.5: per-cell facts the placer rule reads about the river network, built once per model in one O(cells) pass.
 *
 *  <p>JUNCTION BOOST. A junction is a river cell with two or more river inflows whose second-largest accumulation is at least a
 *  fifth of the largest. The inflow with the larger accumulation is the major; every other qualifying inflow is a tributary. The
 *  boost of a tributary is the share of the gold that comes in with it, {@code g(trib) / max(g(trib), g(major), 1e-6)}, so a
 *  creek that carries gold into a barren trunk boosts the reach below the mouth and a barren creek into a golden trunk does not.
 *  The junction's value is the best of its tributaries, and it fades two cells down: the junction, then {@code .6x}, then
 *  {@code .3x}, never lower than another junction's own boost there.
 *
 *  <p>FALL AND RAPID CARRY-OVER. A reach that holds a fall or a rapid ends some distance after the feature does. That distance,
 *  and the feature's kind, are written into the downstream reach (and the ones below it while the distance stays under 510
 *  blocks and no feature of their own interrupts), so a column in a feature-free reach can still sit in the pool below a fall or
 *  the run-out of a rapid. When two features carry into one reach the NEARER wins.
 *
 *  <p>Pure arithmetic over the model's drainage, river network and {@link Deposits}; no transcendental function. */
public final class Confluences {
    /** What kind of feature a carried distance is measured from. */
    public enum Carry {NONE, FALL, RAPID}

    /** Carry stops once it would reach this many blocks (the byte holds 255 x 2). */
    public static final int CARRY_LIMIT=510;

    private final byte[] junction, carry, carryKind;

    public static Confluences of(PlanetModel model) {
        var built=model.derived(Confluences.class);
        if(built!=null) return built;
        synchronized(Confluences.class) {
            built=model.derived(Confluences.class);
            if(built!=null) return built;
            return model.derive(Confluences.class,new Confluences(model));
        }
    }

    /** A fresh pass over the model: what a test asks for to prove that the answer does not depend on what was asked first. */
    public Confluences(PlanetModel model) {
        var grid=model.grid;var drain=model.drainage;var rivers=model.rivers;var deposits=Deposits.of(model);
        int n=grid.count;
        junction=new byte[n];carry=new byte[n];carryKind=new byte[n];

        // ---- junctions: first the major and the best inflow of every river cell, then the qualifying tributaries.
        int[] major=new int[n];double[] majorAcc=new double[n];int[] inflows=new int[n];
        java.util.Arrays.fill(major,-1);
        for(int c=0;c<n;c++) {
            if(!rivers.contains(c)) continue;
            int d=drain.downstream(c);
            if(d<0||d==c||!rivers.contains(d)) continue;
            inflows[d]++;
            double a=drain.accumulation(c);
            if(major[d]<0||a>majorAcc[d]) {major[d]=c;majorAcc[d]=a;}   // ascending cells: the lower index keeps an exact tie
        }
        double[] own=new double[n];
        for(int c=0;c<n;c++) {
            if(!rivers.contains(c)) continue;
            int d=drain.downstream(c);
            if(d<0||d==c||!rivers.contains(d)||inflows[d]<2||major[d]==c) continue;
            if(drain.accumulation(c)<.20*majorAcc[d]) continue;     // too small to be a tributary
            double gt=deposits.placer(Deposits.Ore.GOLD,c),gm=deposits.placer(Deposits.Ore.GOLD,major[d]);
            double share=gt/Math.max(Math.max(gt,gm),1e-6);
            if(share>own[d]) own[d]=share;
        }
        double[] spread=new double[n];
        for(int d=0;d<n;d++) {
            if(own[d]<=0) continue;
            spread[d]=Math.max(spread[d],own[d]);
            int d1=drain.downstream(d);
            if(d1<0||d1==d||!rivers.contains(d1)) continue;
            spread[d1]=Math.max(spread[d1],.6*own[d]);
            int d2=drain.downstream(d1);
            if(d2<0||d2==d1||!rivers.contains(d2)) continue;
            spread[d2]=Math.max(spread[d2],.3*own[d]);
        }
        for(int c=0;c<n;c++) junction[c]=(byte)Math.round(255*Math.min(1,spread[c]));

        // ---- fall and rapid carry-over, in blocks, smaller distance wins.
        int[] dist=new int[n];java.util.Arrays.fill(dist,Integer.MAX_VALUE);
        for(int up=0;up<n;up++) {
            if(!rivers.contains(up)) continue;
            var fall=rivers.waterfall(up);var rapid=rivers.rapid(up);
            if(fall==null&&rapid==null) continue;
            double end;Carry kind;
            if(fall!=null) {end=fall.parameter();kind=Carry.FALL;}
            else {end=rapid.endParameter();kind=Carry.RAPID;}
            double d=(1-Math.min(1,Math.max(0,end)))*rivers.reachLength(up);
            int cell=up;
            while(d<CARRY_LIMIT) {
                int down=drain.downstream(cell);
                if(down<0||down==cell||!rivers.contains(down)) break;
                if(rivers.waterfall(down)!=null||rivers.rapid(down)!=null) break;   // that reach has a feature of its own
                int q=(int)Math.round(d/2)*2;
                if(q>=dist[down]) break;       // a nearer feature already carries here, and on down the chain
                dist[down]=q;carry[down]=(byte)Math.min(255,q/2);carryKind[down]=(byte)kind.ordinal();
                d+=rivers.reachLength(down);cell=down;
            }
        }
    }

    /** 0..1: how much gold a tributary brings in at or just below this cell's junction (RIVER-GOLD 6.5), 0 away from junctions. */
    public double junction(int cell) {return (junction[cell]&0xFF)/255.0;}

    /** Blocks from the end of the nearest fall or rapid above to the START of this cell's reach, quantised to 2; 0 when there is none. */
    public int carry(int cell) {return carryKind[cell]==0?0:(carry[cell]&0xFF)*2;}

    /** The kind of feature {@link #carry} is measured from. */
    public Carry carryKind(int cell) {return Carry.values()[carryKind[cell]];}
}
