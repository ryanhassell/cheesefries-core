package org.realisticworldgen.planet;

/** R204. Whether the water over a column is the sea's.
 *
 *  The sampler fills every column under sea level with water at sea level, so a hollow a few blocks behind the shore
 *  holds water indistinguishable, column by column, from the sea beside it. What makes water the sea is that it joins
 *  open sea, and that is a question only a flood can answer: this one walks from the column through water to a coarse
 *  cell that is sea with sea all round it ({@link Sabkhas#openSea}). A marine cell alone is not enough, since one closed
 *  body of 1,228 columns on CUBE lies inside a marine cell; a cell of sea ringed by sea cannot hold a closed lake.
 *
 *  The walk is on a lattice of every second block, and a step between two lattice columns needs the column between them
 *  under water too, so every path it finds is a real path of water a block wide; a channel narrower than that, off the
 *  lattice, is not followed, and its water is taken for closed. Toward the nearest open sea first; see {@link LatticeWalk}
 *  for why the answer is exact and shared. */
final class SeaFlood extends LatticeWalk {
    /** Lattice columns one walk may visit: a body of water about 2.9 km across. */
    static final int CAP=1<<21;
    private final PlanetModel model;
    private final Sabkhas sabkhas;
    private final int sea;
    SeaFlood(PlanetModel model,Sabkhas sabkhas) {super(2,0,CAP);this.model=model;this.sabkhas=sabkhas;this.sea=model.config.seaLevel();}

    /** Water the sea could fill: under sea level and holding no water above it (a river's own water stands higher). */
    boolean water(int x,int z) {
        var c=model.column(x,z);
        return c.height()<sea&&Double.isFinite(c.water())&&c.water()<=sea+.01;
    }
    @Override boolean passable(int x,int z) {return water(x,z);}
    @Override boolean crossing(int x0,int z0,int x1,int z1) {return water((x0+x1)/2,(z0+z1)/2);}
    @Override boolean goal(int x,int z) {return sabkhas.openSea(x,z);}
    @Override double distance(int x,int z) {return sabkhas.toOpenSea(x,z);}

    /** Whether the water over (x, z) joins open sea. False on dry ground. */
    boolean joins(int x,int z) {
        if(!water(x,z)) return false;
        int lx=floor(x),lz=floor(z);
        // Onto the lattice through water: to each of the four lattice columns around this one along a straight path, the
        // nearest first. Joined if any of them is.
        for(int pass=0;pass<2;pass++) for(int dz=0;dz<=step;dz+=step) for(int dx=0;dx<=step;dx+=step) {
            int px=lx+dx,pz=lz+dz;
            if((Math.abs(px-x)<=1&&Math.abs(pz-z)<=1)!=(pass==0)) continue;
            if(path(x,z,px,pz)&&joined(px,pz)) return true;
        }
        return false;
    }
    /** Water on every column of an L from (x, z) to (px, pz), along x first or along z first. */
    private boolean path(int x,int z,int px,int pz) {
        return leg(x,z,px,z)&&leg(px,z,px,pz)||leg(x,z,x,pz)&&leg(x,pz,px,pz);
    }
    private boolean leg(int x0,int z0,int x1,int z1) {
        int sx=Integer.signum(x1-x0),sz=Integer.signum(z1-z0);
        for(int x=x0,z=z0;;x+=sx,z+=sz) {
            if(!water(x,z)) return false;
            if(x==x1&&z==z1) return true;
        }
    }
}
