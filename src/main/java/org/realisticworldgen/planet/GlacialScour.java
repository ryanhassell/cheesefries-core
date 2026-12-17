package org.realisticworldgen.planet;

/** Transfers the routed glacier's erosion from its bed to the walls its ice can reach.
 *  This is a coarse-field erosion pass, before water routing, not a sampled valley shape. */
final class GlacialScour {
    private GlacialScour() {}

    /** Width and ice thickness grow sublinearly with routed flux. The footprint is at most three
     *  coarse cells and 700 metres from the bed; unresolved width on a coarse preset stays in the
     *  bed cell instead of widening into a multi-kilometre circular basin. */
    static double width(double flux) {return Math.min(700,45+90*Math.sqrt(Math.max(0,flux)/70));}
    static double thickness(double flux) {return Math.min(110,18+16*Math.sqrt(Math.max(0,flux)/70));}

    static float[] spread(PlanetGrid grid,float[] height,float[] cut,float[] flux,int[] downstream,int sea) {
        int count=grid.count;
        float[] scour=new float[count];
        double cell=grid.config.cellWidth();
        for(int i=0;i<count;i++) {
            if(cut[i]<=0||height[i]<=sea) continue;
            // Average along the routed ice only. Isotropic smoothing softened headwalls and spilled
            // the same erosion over divides; a one-pass longitudinal average keeps changes of bed
            // erosion gradual without widening them in every direction.
            double upstream=0;int parents=0,fx=0,fz=0,directionLength=Integer.MAX_VALUE;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;
                int at=grid.neighbor(i,dx,dz);
                if(at==downstream[i]&&dx*dx+dz*dz<directionLength) {fx=dx;fz=dz;directionLength=dx*dx+dz*dz;}
                if(at!=i&&downstream[at]==i&&cut[at]>0) {upstream+=cut[at];parents++;}
            }
            int to=downstream[i];
            double ahead=to>=0&&cut[to]>0?cut[to]:cut[i];
            double abrasion=(2*cut[i]+ahead+(parents>0?upstream/parents:cut[i]))/4;
            scour[i]=(float)Math.max(scour[i],abrasion);
            if(fx==0&&fz==0) continue;
            double len=Math.hypot(fx,fz),ux=fx/len,uz=fz/len;
            double reach=width(flux[i]),ice=thickness(flux[i]);
            int radius=Math.min(3,(int)Math.ceil(reach/cell));
            for(int dz=-radius;dz<=radius;dz++) for(int dx=-radius;dx<=radius;dx++) {
                if(dx==0&&dz==0) continue;
                int at=grid.neighbor(i,dx,dz);
                if(at==i||height[at]<=sea) continue;
                double across=Math.abs(dx*uz-dz*ux)*cell;
                double along=Math.abs(dx*ux+dz*uz)*cell;
                double weight=wallWeight(across,along,cell,reach,height[at]-height[i],ice);
                if(weight<=0) continue;
                // A low neighbouring valley behind a high divide is not in contact with this ice.
                // Check the intervening cells as well as the destination, at most two per transfer.
                int steps=Math.max(Math.abs(dx),Math.abs(dz));double contact=1;
                for(int k=1;k<steps;k++) {
                    int between=grid.neighbor(i,(int)Math.round(dx*k/(double)steps),(int)Math.round(dz*k/(double)steps));
                    contact=Math.min(contact,1-Noise.smooth(Noise.clamp((height[between]-height[i])/ice,0,1)));
                }
                weight*=contact;
                // Max, not a sum: overlapping upstream cells belong to one glacier and cannot
                // repeatedly spend its depth budget on the same wall. No cell loses more than the
                // largest erosion the ice model supplied (currently 46 m).
                scour[at]=(float)Math.max(scour[at],abrasion*weight);
            }
        }
        return scour;
    }

    /** Lateral ice contact fades to zero below the ice surface and at its transverse edge.
     *  Only the short longitudinal interpolation follows the bed; it does not excavate a circular
     *  hollow around each reach. Height above the bed protects a ridge taller than the ice. */
    static double wallWeight(double across,double along,double cell,double width,double rise,double ice) {
        if(across>=width||along>=1.5*cell||rise>=ice) return 0;
        double lateral=Noise.smooth(1-across/width);
        double longitudinal=Noise.smooth(1-along/(1.5*cell));
        double contact=1-Noise.smooth(Noise.clamp(Math.max(0,rise)/ice,0,1));
        return lateral*longitudinal*contact;
    }
}
