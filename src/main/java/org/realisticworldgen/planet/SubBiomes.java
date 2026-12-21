package org.realisticworldgen.planet;

/** Environmental gates and bounded geometry for local surface accents; no new climate biomes. */
public final class SubBiomes {
    private SubBiomes() {}
    public static boolean sulfurRiver(PlanetModel.Sample s,int sea) {
        return !Freezing.freezesMovingWater(s.temperature())&&s.channelDistance()<1&&Double.isFinite(s.water())
                &&s.water()>=sea&&s.height()<s.water()&&!Double.isFinite(s.fallingWater());
    }
    /** Colder than this a closed basin holds ice and snow, not a salt pan. Shared with SedimentTransport's
     *  evaporite classification so the sediment class and the biome can never disagree about the same ground;
     *  it matches the -.45 the model already uses for a frozen spray band. */
    public static final double SALT_FROST=-.45;
    /** Drier than this, evaporation outruns what reaches a closed basin: SedimentTransport's evaporite line. */
    public static final double ARID=.3;
    /** The arid closed basin under a column: ground that ponds (the EVAPORITE class is SedimentTransport's name for
     *  it), in air dry enough to take the water back and not so cold the basin holds ice. */
    public static boolean aridBasin(PlanetModel.Sample s) {
        return s.sediment()==Sediment.EVAPORITE&&s.temperature()>SALT_FROST&&s.moisture()<ARID;
    }
    /** The salt flat's own clauses, which are also the candidate a report counts. What the game places is the
     *  four-argument form below, which gives way to a soda lake's shore. */
    public static boolean saltFlat(PlanetModel.Sample s,int sea) {
        return aridBasin(s)&&s.height()>sea+1&&!Double.isFinite(s.water())&&s.channelDistance()>1.3;
    }
    /** R229 and R205. A salt flat, where a soda lake's shore band or cone, or a sulfur field, does not claim the ground
     *  first. The shore is the
     *  lakebed the water left a few centuries ago, wetted by spray and springs and ringed with tufa, and the flat
     *  beyond it is the basin floor that has been dry for far longer; both are evaporite, and where they overlap the
     *  nearer story is the lake's. Measured on seed 847 to take none of WRAPPED's flats and about a third of SMALL's
     *  and CUBE's, whose flats crowd their soda lakes; every preset keeps most of its salt flats. */
    public static boolean saltFlat(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return saltFlat(s,model.config.seaLevel())&&!SodaLakes.of(model).claims(s,blockX,blockZ)
                &&!SulfurFlats.of(model).claims(s,blockX,blockZ)
                // R384. And to the salar, which is the same evaporite floor with the one property the salt flat does
                // not have: it is the bed of a lake, so it is level to the block and the sampler has drawn it to one
                // datum. The salar is the nearer story where both hold, and the flat keeps every other pan.
                &&Salars.of(model).cover(blockX,blockZ,s.height())==null;
    }
    /** R205. A sulfur flat: the dry floor of an arid basin inside a hydrothermal field where geothermal heat rises under it
     *  ({@link SulfurFlats}). The salt flat's own ground, so the salt flat gives way to it and the two lie side by side. */
    public static boolean sulfurFlat(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return SulfurFlats.of(model).claims(s,blockX,blockZ);
    }
    /** R229. A soda lake's dry ground, its shore band and its cone islands, that the soda lake biome takes. */
    public static boolean sodaShore(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return !Double.isFinite(s.water())||s.water()<=s.height()?SodaLakes.of(model).claims(s,blockX,blockZ):false;
    }
    /** R203. The arid closed basin that did NOT dry: the lake model still stands water in it. A salt flat is the
     *  same basin with the water gone, so the water clause is the difference and the two can never claim one
     *  column. That clause was the largest single cut on the salt flat candidates, 196 to 72 sample columns on
     *  LARGE, because the lake model fills arid closed basins with water, and that water is what this names.
     *
     *  The same two climate lines as the salt flat, read for the whole lake rather than for the column, because a
     *  lake is one body of water; {@link SodaLakes} records the two per-column versions that were measured and
     *  failed. A river channel's water is the river's, and the river biome already takes it. */
    public static boolean sodaLake(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return SodaLakes.of(model).water(s,blockX,blockZ);
    }
    /** R204. The salt flat moved to the coast: see {@link Sabkhas#sabkha}. Never a salt flat's column, never a wetland's,
     *  and never under lake or river water (the rule admits no water above the sea), so it cannot shadow any of them. The
     *  height band is asked first, from the sample alone, so most columns never look the planet's sabkha fields up. */
    public static boolean sabkha(PlanetModel model,PlanetModel.Sample s,int blockX,int blockZ) {
        return Sabkhas.band(s,model.config.seaLevel())&&Sabkhas.of(model).sabkha(s,blockX,blockZ);
    }
    /** A volcanic shore the surf could not sort: the parent basalt the surface builder lays there, broken with
     *  blackstone and tuff. {@code shore} is the class the surface builder lays, {@link Shores#sediment}. The SEDIMENT
     *  decides it, and not the rock province, since R227: every crust thinner than continental is volcanic province,
     *  which is most coasts, and the province test was repainting the sand R167's surf rule had sorted — about half
     *  of the margin — into black rock under a beach. A volcanic coast the waves did sort is a beach of its sand. */
    public static boolean volcanicShore(PlanetModel.Sample s,Sediment shore,int sea) {
        return shore==Sediment.VOLCANIC
                &&s.height()>=sea-3&&s.height()<=sea+4&&s.channelDistance()>1.3
                &&(!Double.isFinite(s.water())||s.water()<=sea);
    }
    private static int springOffset(long seed,int x,int z,long salt) {
        return 6+(int)(roll(seed,x,z,salt)*4);
    }
    /** One deterministic winner within 40 blocks. Compare the other chunks' rolls only:
     *  no neighbour terrain reads, placement history or order dependency. */
    public static SpringPool springCandidate(long seed,PlanetGrid grid,int minX,int minZ) {
        int mx=grid.wrapBlock(minX),mz=grid.wrapBlock(minZ);
        int lx=springOffset(seed,mx,mz,0x61A2L),lz=springOffset(seed,mx,mz,0x61A3L);
        double rank=roll(seed,mx+lx,mz+lz,0x5F21A6L);
        if(rank>=.065) return null;
        // Offsets range from 6 to 9. A centre three chunks away is at least 45 blocks away.
        for(int j=-32;j<=32;j+=16) for(int i=-32;i<=32;i+=16) {
            if(i==0&&j==0) continue;
            int nx=grid.wrapBlock(mx+i),nz=grid.wrapBlock(mz+j);
            int ox=springOffset(seed,nx,nz,0x61A2L),oz=springOffset(seed,nx,nz,0x61A3L);
            int dx=i+ox-lx,dz=j+oz-lz;
            if(dx*dx+dz*dz>=40*40) continue;
            double other=roll(seed,nx+ox,nz+oz,0x5F21A6L);
            if(other<rank||other==rank&&(nx<mx||nx==mx&&nz<mz)) return null;
        }
        return new SpringPool(seed,minX+lx,minZ+lz,mx+lx,mz+lz);
    }

    /** A short curved run of overlapping lobes around a single vent. The outside
     *  bank follows the water one block out, with higher mineral lips on one side. */
    public static final class SpringPool {
        public static final int RADIUS=5;
        private static final int SIDE=2*RADIUS+1;
        private static final byte WATER=1,BANK=2,LIP=3;
        private final byte[] cells=new byte[SIDE*SIDE];
        public final int x,z;

        public SpringPool(long seed,int x,int z) {
            this(seed,x,z,x,z);
        }
        // Write to this chunk, but repeat the same outline across a wrapped seam.
        private SpringPool(long seed,int worldX,int worldZ,int x,int z) {
            this.x=worldX;this.z=worldZ;
            double angle=roll(seed,x,z,0x5310L)*2*Math.PI;
            double ax=Math.cos(angle),az=Math.sin(angle);
            double tail=.6+roll(seed,x,z,0x5311L)*1.5,nose=1.4+roll(seed,x,z,0x5312L)*1.5;
            double bend=(roll(seed,x,z,0x5313L)-.5)*2.8;
            double width=1.45+roll(seed,x,z,0x5314L)*.95;
            double tip=1.05+roll(seed,x,z,0x5315L)*.85;
            int minX=0,maxX=0,minZ=0,maxZ=0,count=0;
            for(int i=-6;i<=6;i++) {
                double t=i/6.,u=t*(t<0?tail:nose),v=bend*t*t;
                double cx=ax*u-az*v,cz=az*u+ax*v;
                double r=Noise.lerp(width,t<0?1.2:tip,t*t);
                for(int dz=-4;dz<=4;dz++) for(int dx=-4;dx<=4;dx++) {
                    if(dx*dx+dz*dz>16) continue;
                    double a=dx-cx,b=dz-cz;
                    if(a*a+b*b<=r*r&&!springWater(dx,dz)) {
                        cells[index(dx,dz)]=WATER;
                        minX=Math.min(minX,dx);maxX=Math.max(maxX,dx);
                        minZ=Math.min(minZ,dz);maxZ=Math.max(maxZ,dz);
                        count++;
                    }
                }
            }
            // A small oval can round to a perfect rectangle. Clip its forward
            // corner before tracing the bank, keeping the vent and a connected pool.
            if(count==(maxX-minX+1)*(maxZ-minZ+1))
                cells[index(ax>0?maxX:minX,az>0?maxZ:minZ)]=0;
            for(int dz=-RADIUS;dz<=RADIUS;dz++) for(int dx=-RADIUS;dx<=RADIUS;dx++) {
                if(springWater(dx,dz)) continue;
                if(!springWater(dx-1,dz)&&!springWater(dx+1,dz)
                        &&!springWater(dx,dz-1)&&!springWater(dx,dz+1)) continue;
                double bank=az*dx-ax*dz;
                cells[index(dx,dz)]=bank>1.5+roll(seed,x+dx,z+dz,0x5316L)*1.6?LIP:BANK;
            }
        }
        private static int index(int dx,int dz) {return (dz+RADIUS)*SIDE+dx+RADIUS;}
        private byte cell(int dx,int dz) {
            return dx< -RADIUS||dx>RADIUS||dz< -RADIUS||dz>RADIUS?0:cells[index(dx,dz)];
        }
        public boolean contains(int dx,int dz) {return cell(dx,dz)!=0;}
        public boolean springWater(int dx,int dz) {return cell(dx,dz)==WATER;}
        public int springTop(int base,int dx,int dz) {
            byte c=cell(dx,dz);
            return c==0?base:base+(c==LIP?2:1);
        }
    }
    // Coordinate-free callers get one consistent reference pool.
    private static final SpringPool DEFAULT_SPRING=new SpringPool(0,0,0);
    public static boolean springWater(int dx,int dz) {return DEFAULT_SPRING.springWater(dx,dz);}
    public static int springTop(int base,int dx,int dz) {return DEFAULT_SPRING.springTop(base,dx,dz);}
    public static double roll(long seed,int x,int z,long salt) {
        return Noise.unit(seed^salt^((long)x*0x9e3779b97f4a7c15L)^((long)z*0x632be59bd9b4e019L));
    }
    /** R249. Where a salt flat's halite floor gives way to a patch of calcite: the basin's carbonate mud showing through where
     *  the salt is thin, in patches about twenty blocks across over a fifth of the floor. The decoration and the reports read
     *  this one answer. The patches used to be plain value noise over its contour, whose lattice drew them as rounded
     *  rectangles square to the block axes; that went unseen while the floor was as grainy as the calcite, and the first
     *  render of the smooth halite floor showed a row of them as soft-cornered boxes (R168). They are the sulfur flats'
     *  warped, turned two-octave field now, whose contours wander. */
    public static boolean saltFlatCalcite(long seed,int x,int z) {return SulfurDressing.blob(seed^0xCA1C17EL,x,z,23)>.35;}
    public static double patch(long seed,int x,int z,long salt,double width) {
        return Noise.value(seed^salt,x/width,0,z/width);
    }
}
