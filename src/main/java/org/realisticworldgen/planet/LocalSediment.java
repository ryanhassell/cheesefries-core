package org.realisticworldgen.planet;

/** Settling of the incision supply inside one fine-erosion domain. The receiver graph and every
 *  fill ceiling are fixed inputs. Exports leave this domain; overlapping tiles never consume one
 *  another's exports, so this is a local budget, not a globally conserved sediment simulation. */
final class LocalSediment {
    private LocalSediment() {}
    /** Volumes in cubic metres, over the complete simulated tile including its halo. */
    record Budget(double source,double deposited,double exported,int filledCells) {}

    /** Source and work are metres of material over equal-area cells. Fixed pins and open edges
     *  export their incoming load. Held landforms cannot receive deposits but carry load onward.
     *  The order is outlets first, so the reverse walk visits every donor before its receiver. */
    static Budget settle(double[] height,double[] cap,double[] source,int[] order,int[] receiver,
                         boolean[] fixed,boolean[] held,boolean[] outlet,double cellArea,double[] work) {
        if(!(cellArea>0)||!Double.isFinite(cellArea))throw new IllegalArgumentException("finite positive cell area required");
        double supplied=0,laid=0,exported=0;int cells=0;
        for(int k=0;k<source.length;k++) {
            if(!Double.isFinite(source[k])||source[k]<0)throw new IllegalArgumentException("invalid incision supply at "+k);
            supplied+=source[k];work[k]=source[k];
        }
        for(int q=order.length-1;q>=0;q--) {
            int k=order[q],r=receiver[k];double load=work[k];
            if(fixed[k]||outlet[k]||r<0||r==k) {exported+=load;continue;}
            if(!held[k]&&load>0&&cap[k]>height[k]) {
                double before=height[k],next=Math.min(cap[k],before+Math.min(load,cap[k]-before));
                // Count the actual representable height change, never spend a rounded-up ulp
                // larger than the arriving volume, and pass the exact remainder downstream.
                if(next-before>load)next=Math.nextDown(next);
                double placed=Math.max(0,next-before);
                if(placed>0) {height[k]=next;load-=placed;laid+=placed;cells++;}
            }
            work[r]+=load;
        }
        return new Budget(supplied*cellArea,laid*cellArea,exported*cellArea,cells);
    }
}
