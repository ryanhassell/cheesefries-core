package org.realisticworldgen.planet;

import java.util.Arrays;

public final class ClosedBasins {
    private ClosedBasins() {}
    /** Units of the drainage's discharge (a cell's stored moisture is the rain it adds) that a closed lake's cell takes off
     *  by evaporation. An arid lake gathering a catchment ten to twenty times its area, as Mono Lake's is, sees five or so
     *  units a cell here; the soda-climate lakes measured on MEDIUM at seed 847 run up to 16, and then jump to 126. */
    static final double EVAPORATES=20;

    /** Whether a lake's climate is the closed basin's: dry and warm enough for its inflow to evaporate, and standing over the
     *  sea. {@link SodaLakes} sites by the same test. */
    public static boolean arid(double moisture,double temperature,double level,int sea) {
        return moisture<SubBiomes.ARID&&temperature>SubBiomes.SALT_FROST&&level>sea+1;
    }

    /** Sums the discharge afresh in the flood's order, closes the lakes that evaporate what runs into them (marking their cells
     *  in {@code drainage}), and sums it again with their outflow cut. Returns how many lakes it closed. */
    static int close(PlanetGrid grid,Drainage drainage,LakeGraph lakes,float[] height,float[] moisture,float[] temperature,int sea) {
        int[] order=drainage.floodOrder();
        Arrays.fill(drainage.closed,false);
        drainage.accumulate(order,height,moisture,sea);
        int n=lakes.lakes().size();
        double[] wet=new double[n],warm=new double[n],inflow=new double[n];int[] cells=new int[n];
        for(int i=0;i<grid.count;i++) {
            int id=lakes.lake(i);
            if(id>=0) {cells[id]++;wet[id]+=moisture[i];warm[id]+=temperature[i];}
            // What runs in from outside the lake, on the discharge before any basin is closed: a closed lake upstream is
            // counted as though it spilled, which can only err toward leaving a lake open.
            int to=drainage.downstream(i);
            if(to>=0) {int into=lakes.lake(to);if(into>=0&&into!=id) inflow[into]+=drainage.accumulation(i);}
        }
        boolean[] closedLake=new boolean[n];int closing=0;
        for(int id=0;id<n;id++) {
            if(cells[id]==0) continue;
            closedLake[id]=arid(wet[id]/cells[id],warm[id]/cells[id],lakes.lakes().get(id).level(),sea)&&inflow[id]/cells[id]<=EVAPORATES;
            if(closedLake[id]) closing++;
        }
        if(closing==0) return 0;
        for(int i=0;i<grid.count;i++) {int id=lakes.lake(i);drainage.closed[i]=id>=0&&closedLake[id];}
        drainage.accumulate(order,height,moisture,sea);
        return closing;
    }
}
