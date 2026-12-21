package org.realisticworldgen.planet;

/** ONE ORE BODY: where it is, how big, and which of its blocks are ore, which are the rock the ore came in, and which are
 *  the alteration round it. A pure function of the deposit's own numbers and a block's position, so a body that crosses a
 *  chunk border is laid by each chunk from the same answer (docs/PLAN-ore.md).
 *
 *  Nothing here knows a block. {@link #part} says WHAT a position is in the body ({@link Deposits.Part}); the fabric side
 *  ({@code DepositBlocks}) says which block that is, and whether the block already there may be replaced. */
public final class Deposit {
    public final Deposits.Type type;
    /** The planet's key mixed with the tile and the index in it: the deposit's own noise and its order among its neighbours. */
    public final long seed;
    /** The centre, in blocks. A pipe's, a stock's and a vein's is the middle of its TOP; a bed's and a pod's is the middle of it. */
    public final double x,z;
    /** The datum, in blocks: the top of a pipe, stock, vein or dike, and the middle of a bed, seam or pod. */
    public final double y;
    /** Size. A pipe's top radius, depth and grade; a bed's, seam's and pod's two horizontal half-axes and its thickness or
     *  vertical half-axis; a vein's strike half-length, depth and thickness. See each shape. */
    public final double a,b,c;
    /** Azimuth of the body's long axis, and the cosine and sine of it. */
    public final double phi,cos,sin;
    /** Shape-specific numbers: a pipe's tilt (x and z) and cap depth; a seam's dips and the spacing of its second seam; a
     *  lode's vein count, spacing, tilt and shoot grade; a stock's table depth and grade. */
    public final double p0,p1,p2,p3;
    /** True for the one body the planet builder put at the best available cell because the seed gave this ore no host at all
     *  (or none a player could be sent to). It is laid wherever it stands, host or not. */
    public final boolean promoted;
    /** True for the guaranteed body of an ore, promoted or not. */
    public final boolean anchor;
    /** RK-1: the province of the rock at the body's centre, read ONCE when the body is made (and copied by {@link #shifted}, so a
     *  wrapped planet's copies agree). It picks the vein rock of a banded iron body (and is there for any later type that needs it): red jaspilite on a CRATON, quartzite elsewhere.
     *  Null for a body built by hand (a test's), which then reads as the old rule. It is NOT an input of any part: no body moves. */
    public final Geology.Province province;
    public final int minX,maxX,minY,maxY,minZ,maxZ;
    /** The centre's block and the rest of it: every shape is drawn in coordinates relative to these, so a body copied a whole
     *  planet's width over (a wrapped planet repeats) is the same body to the block. */
    private final int ox,oz;
    private final double fx,fz;

    /** WN-F2: the cells of a fossil (a skeleton in {@code p0 = creature ordinal}, or an ammonite pavement turned {@code p0} quarter
     *  turns and dipping {@code p1}, {@code p2} per block), null for every other body. Built from the deposit's own seed, so any copy of
     *  the body (a wrapped planet's) is the same fossil to the cell. */
    private final FossilBed bed;
    /** The body's lowest vertical cell (the datum minus half its height) and its horizontal half-sizes, for a fossil. */
    private final int bedY0,bedHx,bedHz;

    Deposit(Deposits.Type type,long seed,double x,double z,double y,double a,double b,double c,double phi,
            double p0,double p1,double p2,double p3,boolean promoted,boolean anchor) {
        this(type,seed,x,z,y,a,b,c,phi,p0,p1,p2,p3,promoted,anchor,null,null);
    }
    /** A body at a stated province: what {@code Deposits.make} builds, and a test's seam for a craton or a metamorphic body (RK-1). */
    public Deposit(Deposits.Type type,long seed,double x,double z,double y,double a,double b,double c,double phi,
            double p0,double p1,double p2,double p3,boolean promoted,boolean anchor,Geology.Province province) {
        this(type,seed,x,z,y,a,b,c,phi,p0,p1,p2,p3,promoted,anchor,null,province);
    }
    private Deposit(Deposits.Type type,long seed,double x,double z,double y,double a,double b,double c,double phi,
            double p0,double p1,double p2,double p3,boolean promoted,boolean anchor,FossilBed made,Geology.Province province) {
        this.type=type;this.seed=seed;this.x=x;this.z=z;this.y=y;this.a=a;this.b=b;this.c=c;this.phi=phi;
        ox=(int)Math.floor(x);oz=(int)Math.floor(z);fx=x-ox;fz=z-oz;
        cos=Math.cos(phi);sin=Math.sin(phi);this.p0=p0;this.p1=p1;this.p2=p2;this.p3=p3;this.promoted=promoted;this.anchor=anchor;this.province=province;
        if(type.fossil()) {
            bed=made!=null?made:type==Deposits.Type.AMMONITE_PAVEMENT?FossilBed.pavement(seed,(int)p0)
                    :FossilBed.of(FossilAnatomy.build(FossilAnatomy.Creature.values()[(int)p0],seed));
            bedHx=bed.nx/2;bedHz=bed.nz/2;bedY0=(int)Math.floor(y)-(bed.isPavement()?0:bed.ny/2);
        } else {bed=null;bedHx=bedHz=bedY0=0;}
        double reach=switch(type) {
            case KIMBERLITE_PIPE->a*1.25+Math.hypot(p0,p1)*b+2;
            case COAL_SEAM,REDBED_COPPER,SANDSTONE_OPAL,IRON_CRUST,LATERITE_IRON->Math.max(a,b)+4;
            case BANDED_IRON,REEF_PLATINUM->Math.max(a,b)+6;
            case SKARN_IRON,SKARN_COPPER,GALENA_ZINC,SKARN_LEAD_ZINC,BASALT_SAPPHIRE,SCHIST_GARNET,SERPENTINE_JADE->Math.max(a,b)*1.45+3;
            case PORPHYRY_COPPER->a*1.5+3;
            case GOLD_LODE,EPITHERMAL_GOLD,GREISEN_TIN,GRANITE_URANIUM,FLUORITE_VEIN->Math.hypot(a,(p0*p1)*.5+c*3)+10+Math.abs(p2)*b;
            case CINNABAR_STOCKWORK->a*1.25+3;
            case MARBLE_LAPIS,MARBLE_RUBY->Math.max(a,b)*1.45+3;
            case PEGMATITE_EMERALD->Math.hypot(a,c*3)+8+Math.abs(p2)*b;
            case FOSSIL_WHALE,FOSSIL_SAUROPOD,FOSSIL_MARINE_REPTILE,AMMONITE_PAVEMENT->Math.max(bed.nx,bed.nz)/2.0+2;
        };
        int r=(int)Math.ceil(reach);
        minX=(int)Math.floor(x)-r;maxX=(int)Math.floor(x)+r;minZ=(int)Math.floor(z)-r;maxZ=(int)Math.floor(z)+r;
        double lo,hi;
        switch(type) {
            case KIMBERLITE_PIPE,PORPHYRY_COPPER,CINNABAR_STOCKWORK->{lo=y-b-1;hi=y+1;}
            case GOLD_LODE,EPITHERMAL_GOLD,GREISEN_TIN,GRANITE_URANIUM,FLUORITE_VEIN,PEGMATITE_EMERALD->{lo=y-b-3;hi=y+3;}
            case COAL_SEAM->{double slope=(Math.abs(p0)+Math.abs(p1))*Math.max(a,b);lo=y-p2-c-slope-5;hi=y+c+slope+5;}
            case BANDED_IRON,REEF_PLATINUM->{double slope=(Math.abs(p0)+Math.abs(p1))*Math.max(a,b);lo=y-c-slope-6;hi=y+c+slope+6;}
            case REDBED_COPPER,SANDSTONE_OPAL,IRON_CRUST,LATERITE_IRON->{double slope=(Math.abs(p0)+Math.abs(p1))*Math.max(a,b);lo=y-c-slope-4;hi=y+c+slope+4;}
            case SKARN_IRON,SKARN_COPPER,GALENA_ZINC,SKARN_LEAD_ZINC,BASALT_SAPPHIRE,SCHIST_GARNET,SERPENTINE_JADE,MARBLE_LAPIS,MARBLE_RUBY->{lo=y-c*1.5-2;hi=y+c*1.5+2;}
            case FOSSIL_WHALE,FOSSIL_SAUROPOD,FOSSIL_MARINE_REPTILE->{lo=bedY0-1;hi=bedY0+bed.ny;}
            case AMMONITE_PAVEMENT->{lo=Math.floor(y)-5;hi=Math.floor(y)+5;}
            default->{lo=y-1;hi=y+1;}
        }
        minY=Math.max(Deposits.FLOOR,(int)Math.floor(lo));maxY=(int)Math.ceil(hi);
    }

    public boolean touches(int cx0,int cz0,int cx1,int cz1) {return maxX>=cx0&&minX<=cx1&&maxZ>=cz0&&minZ<=cz1;}
    /** The ore this body carries, or null for a body that is not ore (see the extension point in {@link Deposits}). */
    public Deposits.Ore ore() {return type.ore;}
    public boolean isOre() {return type.ore!=null;}

    private static long key(long seed,int x,int y,int z) {return Noise.mix(seed^(x*0x9E3779B97F4A7C15L)^(y*0x632BE59BD9B4E019L)^(z*0x85157AF5D66D8415L));}
    /** A uniform draw in [0,1) that belongs to this block alone. */
    private static double hash(long seed,int x,int y,int z) {return (key(seed,x,y,z)>>>11)*0x1.0p-53;}
    /** A draw that belongs to a 2 x 2 x 2 group of blocks: ore comes in clusters of a few blocks, never single grains. */
    private static double cluster(long seed,int x,int y,int z) {return hash(seed,x>>1,y>>1,z>>1);}

    // Skip barren groups cheaply during river sampling. Only part() proves ore.
    boolean diamondCluster(int x,int y,int z) {return cluster(seed^0xD1A40DL,x-ox,y,z-oz)<2*c;}

    double veinOffset(int k) {
        long sk=seed+k*0x9E3779B97F4A7C15L;
        return (k-((int)p0-1)*.5)*p1+(Noise.unit(sk^0x33L)-.5)*p1*.5;
    }

    /** What the body is at a block, or {@link Deposits.Part#NONE}. */
    public Deposits.Part part(int bx,int by,int bz) {
        if(bx<minX||bx>maxX||bz<minZ||bz>maxZ||by<minY||by>maxY) return Deposits.Part.NONE;
        return rawPart(bx,by,bz);
    }
    /** The shape alone, with no bounds: what a test asks to prove the bounds hold the whole of the body. */
    Deposits.Part rawPart(int bx,int by,int bz) {
        bx-=ox;bz-=oz;
        return switch(type) {
            case KIMBERLITE_PIPE->pipe(bx,by,bz);
            case COAL_SEAM->seam(bx,by,bz,true);
            case REDBED_COPPER,SANDSTONE_OPAL->seam(bx,by,bz,false);
            case BANDED_IRON,REEF_PLATINUM->banded(bx,by,bz);
            case IRON_CRUST->crust(bx,by,bz);
            case LATERITE_IRON->laterite(bx,by,bz);
            case SKARN_IRON,SKARN_COPPER,GALENA_ZINC,SKARN_LEAD_ZINC,BASALT_SAPPHIRE,SCHIST_GARNET,SERPENTINE_JADE->pod(bx,by,bz,false);
            case MARBLE_LAPIS,MARBLE_RUBY->pod(bx,by,bz,true);
            case PORPHYRY_COPPER->porphyry(bx,by,bz);
            case GOLD_LODE,EPITHERMAL_GOLD,GREISEN_TIN,GRANITE_URANIUM,FLUORITE_VEIN->lode(bx,by,bz);
            case CINNABAR_STOCKWORK->stockwork(bx,by,bz);
            case PEGMATITE_EMERALD->dike(bx,by,bz);
            case FOSSIL_WHALE,FOSSIL_SAUROPOD,FOSSIL_MARINE_REPTILE,AMMONITE_PAVEMENT->fossil(bx,by,bz,Integer.MAX_VALUE);
        };
    }

    // ---------------------------------------------------------------------------------------------------- fossils (WN-F2)

    /** The fossil's cell for a block (relative x and z), or null when the block is outside its grid. {@code [gx, gy, gz]}. */
    private int[] bedCell(int rx,int by,int rz) {
        int gx=rx+bedHx,gz=rz+bedHz;
        int gy;
        if(bed.isPavement()) {
            // one bedding plane, tilted a little by the dip of the bed: the layer the plane is at over this column
            int layer=(int)Math.floor(y)+(int)Math.round(p1*rx+p2*rz);
            if(by!=layer) return null;
            gy=0;
        } else gy=by-bedY0;
        if(gx<0||gz<0||gy<0||gx>=bed.nx||gz>=bed.nz||gy>=bed.ny) return null;
        return new int[]{gx,gy,gz};
    }
    private Deposits.Part fossil(int rx,int by,int rz,int depth) {
        var g=bedCell(rx,by,rz);
        if(g==null||!bed.bone(g[0],g[1],g[2])) return Deposits.Part.NONE;
        if(depth!=Integer.MAX_VALUE&&!FossilAnatomy.keep(depth,g[0],g[1],g[2],bed.seed)) return Deposits.Part.NONE;
        if(bed.isPavement()) return bed.ring(g[0],g[1],g[2])?Deposits.Part.CAP:Deposits.Part.GANGUE;
        return bed.coal(g[0],g[1],g[2])?Deposits.Part.ORE:Deposits.Part.GANGUE;
    }

    /** WEATHERING (design 6.3): what a fossil is at a block when the ground of its column is {@code depth} blocks above the block.
     *  Under 3 blocks only 40% of the bone cells are left, 3 to 8 70%, deeper all, in clumps; canyon rims are fragments, cave
     *  walls and the deep walls nearly whole. {@link Deposits.Part#ORE} is coal ore, {@link Deposits.Part#GANGUE} bone (an ammonite
     *  pavement's bone is its core and belemnites, {@link Deposits.Part#CAP} its calcite shell). Other bodies ignore the depth. */
    public Deposits.Part partAtDepth(int bx,int by,int bz,int depth) {
        if(bx<minX||bx>maxX||bz<minZ||bz>maxZ||by<minY||by>maxY) return Deposits.Part.NONE;
        if(bed==null) return rawPart(bx,by,bz);
        return fossil(bx-ox,by,bz-oz,depth);
    }
    /** The block axis (0 x, 1 y, 2 z) of the bone at a block, which is the axis of its bone_block; 0 where there is none. */
    public int boneAxis(int bx,int by,int bz) {
        if(bed==null) return 0;
        var g=bedCell(bx-ox,by,bz-oz);
        return g==null?0:bed.axis(g[0],g[1],g[2]);
    }
    /** The fossil's cells (null for any other body): for censuses, tests and pictures. */
    public FossilBed bed() {return bed;}

    /** A fossil body of {@code type} at a place, from the draws of {@code seed}: a test's and a picture tool's seam. {@code variant}
     *  picks the creature of a whale or marine reptile (0 or 1) and the quarter turn of a pavement. */
    public static Deposit fossil(Deposits.Type type,long seed,double x,double z,double y,int variant) {
        if(!type.fossil()) throw new IllegalArgumentException(type+" is not a fossil");
        double p0=switch(type) {
            case FOSSIL_WHALE->variant==0?FossilAnatomy.Creature.BASILOSAURID.ordinal():FossilAnatomy.Creature.BALEEN_WHALE.ordinal();
            case FOSSIL_SAUROPOD->FossilAnatomy.Creature.TITANOSAUR.ordinal();
            case FOSSIL_MARINE_REPTILE->variant==0?FossilAnatomy.Creature.ICHTHYOSAUR.ordinal():FossilAnatomy.Creature.MOSASAUR.ordinal();
            default->variant&3;
        };
        return new Deposit(type,seed,x,z,y,0,0,0,0,p0,0,0,0,false,false);
    }

    // ------------------------------------------------------------------------------------------------------ shapes

    /** KIMBERLITE PIPE (a diatreme). A carrot of volcanic breccia rising from the mantle: widest at the top, closing to a
     *  dyke at depth, leaning a little, with an outline that is never a circle. The top {@code p2} blocks are the
     *  crater-and-diatreme facies (volcaniclastic breccia and tuff, barren); under that is the hypabyssal "blue ground", dark
     *  serpentinised kimberlite with patches of the mantle rock it carried up, and the diamonds are scattered through it in
     *  clusters at the pipe's own {@code c} grade. A barren pipe has grade 0: most real ones are. */
    private Deposits.Part pipe(int bx,int by,int bz) {
        double dy=y-by;if(dy<0||dy>b) return Deposits.Part.NONE;
        double t=dy/b,dx=bx+.5-(fx+p0*dy),dz=bz+.5-(fz+p1*dy);
        double r=a*(1-.72*Math.pow(t,.85));
        double d2=dx*dx+dz*dz;
        if(d2>r*r*1.5876) return Deposits.Part.NONE;                     // 1.26 x r is the most the outline can reach
        double ang=Math.atan2(dz,dx);
        r*=1+.13*Noise.value(seed,Math.cos(ang)*1.7+by*.011,Math.sin(ang)*1.7,by*.017+3.1);
        if(d2>r*r) return Deposits.Part.NONE;
        if(dy<p2) return Deposits.Part.CAP;
        if(c>0&&dy>p2+3&&diamondCluster(bx+ox,by,bz+oz)&&hash(seed^0x5EEDL,bx,by,bz)<.5) return Deposits.Part.ORE;
        if(Noise.value(seed^0x7E1100L,bx/5.5,by/5.5,bz/5.5)>.42) return Deposits.Part.HALO;      // mantle xenolith
        return Deposits.Part.GANGUE;
    }

    /** A STRATIFORM SEAM: coal in a basin's measures, copper at the red-bed contact. A sheet in an ellipse, tilted by the
     *  basin's dip and rolled by its folds, thickest in the middle and pinching out to the edge in lenses; coal splits into a
     *  second seam below the first, and a seam is cut by thin partings of the rock it lies in. */
    private Deposits.Part seam(int bx,int by,int bz,boolean coal) {
        double dx=bx+.5-fx,dz=bz+.5-fz,u=dx*cos+dz*sin,v=-dx*sin+dz*cos;
        double rho2=(u/a)*(u/a)+(v/b)*(v/b);if(rho2>1) return Deposits.Part.NONE;
        double lens=.5+1.1*Noise.value(seed^0x1E45L,u/52,0,v/52);
        double thick=c*Noise.clamp((lens-.38)/.34,0,1)*Math.sqrt(1-rho2);
        if(thick<.9) return Deposits.Part.NONE;
        double yc=y+p0*u+p1*v+2.1*Noise.value(seed^0xF01DL,u/43,0,v/61)+1.2*Noise.value(seed^0xF02DL,u/17,0,v/23);
        boolean in=Math.abs(by+.5-yc)<=thick*.5;
        if(!in&&p2>0) in=Math.abs(by+.5-(yc-p2-1.6*Noise.value(seed^0x5E4DL,u/60,0,v/60)))<=thick*.42;
        if(!in) return Deposits.Part.NONE;
        if(hash(seed^0x9A47L,bx,by,bz)<(coal?.1:.18)) {
            // NO-4: a further draw in the gaps of a coal seam alone gives amber; the coal cells themselves are unchanged.
            return coal&&hash(seed^0xA3B2L,bx,by,bz)<AMBER_SHARE?Deposits.Part.AMBER:Deposits.Part.NONE;
        }
        return Deposits.Part.ORE;
    }

    /** A BANDED IRON FORMATION: iron oxide and chert in thin alternating layers, a bed some blocks thick laid down on an old
     *  sea floor, folded since and eroded to a lens. The layers follow the bed's own rolled surface, so a cliff face shows
     *  them tilted and waved, and the iron layers are thicker in places than in others. */
    private Deposits.Part banded(int bx,int by,int bz) {
        double dx=bx+.5-fx,dz=bz+.5-fz,u=dx*cos+dz*sin,v=-dx*sin+dz*cos;
        double rho2=(u/a)*(u/a)+(v/b)*(v/b);if(rho2>1) return Deposits.Part.NONE;
        double yc=y+p0*u+p1*v+3.2*Noise.value(seed^0xBF01L,u/71,0,v/83)+1.4*Noise.value(seed^0xBF02L,u/23,0,v/29);
        double half=c*Math.pow(1-rho2,.6);
        double s=by+.5-yc;if(Math.abs(s)>half) return Deposits.Part.NONE;
        int ore=(int)p2,chert=(int)p3,m=Math.floorMod((int)Math.floor(s+c),ore+chert);
        int extra=Noise.value(seed^0xBF03L,u/15,by*.7,v/15)>.3?1:0;
        return m<ore+extra?Deposits.Part.ORE:Deposits.Part.GANGUE;
    }

    /** A thin IRON CRUST: bog iron where groundwater comes up through wet lowland and laterite where tropical weathering
     *  concentrates the iron: a nodular sheet a block or two thick, in patches. */
    private Deposits.Part crust(int bx,int by,int bz) {
        double dx=bx+.5-fx,dz=bz+.5-fz,u=dx*cos+dz*sin,v=-dx*sin+dz*cos;
        double rho2=(u/a)*(u/a)+(v/b)*(v/b);if(rho2>1) return Deposits.Part.NONE;
        double yc=y+1.3*Noise.value(seed^0xC401L,u/21,0,v/27)+p0*u+p1*v;
        double thick=c*Noise.clamp((.5+1.2*Noise.value(seed^0xC402L,u/19,0,v/19)-.25)/.4,0,1)*(1-rho2);
        if(thick<.8||Math.abs(by+.5-yc)>thick*.5) return Deposits.Part.NONE;
        return hash(seed^0xC403L,bx,by,bz)<.78?Deposits.Part.ORE:Deposits.Part.NONE;
    }

    /** RK-2: a LATERITE CAP, the thick form of the iron crust: a lens of the rock laterite, five or six blocks through at its heart and feathering
     *  out to nothing at the rim, with the Limonite in clusters of a few blocks in it. Laid under the ground (see {@code Deposits.make}). */
    private Deposits.Part laterite(int bx,int by,int bz) {
        double dx=bx+.5-fx,dz=bz+.5-fz,u=dx*cos+dz*sin,v=-dx*sin+dz*cos;
        double rho2=(u/a)*(u/a)+(v/b)*(v/b);if(rho2>1) return Deposits.Part.NONE;
        double yc=y+1.6*Noise.value(seed^0xC411L,u/25,0,v/31)+p0*u+p1*v;
        double thick=c*Noise.clamp((.5+1.2*Noise.value(seed^0xC412L,u/23,0,v/23)-.1)/.4,0,1)*(1-rho2);
        if(thick<1.2||Math.abs(by+.5-yc)>thick*.5) return Deposits.Part.NONE;
        return cluster(seed^0xC413L,bx,by,bz)<.42&&hash(seed^0xC414L,bx,by,bz)<.85?Deposits.Part.ORE:Deposits.Part.GANGUE;
    }

    /** A POD: an ellipsoid of altered rock with the ore in its heart. A magnetite skarn is a pod of calc-silicate rock where
     *  an intrusion cooked limestone, iron in its core; a lapis pod is a lens of white marble with the lapis in clusters in it. */
    private Deposits.Part pod(int bx,int by,int bz,boolean lapis) {
        double dx=bx+.5-fx,dz=bz+.5-fz,u=dx*cos+dz*sin,v=-dx*sin+dz*cos,w=by+.5-y;
        double wob=1+.3*Noise.value(seed^0x90D1L,bx/6.0,by/6.0,bz/6.0);
        double rho2=((u/a)*(u/a)+(v/b)*(v/b)+(w/c)*(w/c))*wob*wob;
        if(rho2>1) return Deposits.Part.NONE;
        if(lapis) {
            if(rho2<.62&&cluster(seed^0x1A91L,bx,by,bz)<p0&&hash(seed^0x1A92L,bx,by,bz)<.65) return Deposits.Part.ORE;
            return Deposits.Part.GANGUE;
        }
        if(rho2<.5&&hash(seed^0x5CA2L,bx,by,bz)<.58) {
            // Both sulphides occupy the same lens. Decide the mineral only after
            // the ore roll so the split cannot increase the grade of the pod.
            return type.second==Deposits.Ore.ZINC&&hash(seed^0x5CA4L,bx,by,bz)<.4
                    ?Deposits.Part.SECOND:Deposits.Part.ORE;
        }
        return rho2<.84||hash(seed^0x5CA3L,bx,by,bz)<.5?Deposits.Part.GANGUE:Deposits.Part.NONE;
    }

    /** A PORPHYRY: a stock of intrusive rock under a volcanic arc, with the copper in a shell of veinlets round a barren
     *  core, zoned by the WATER TABLE (the cap's depth, {@code p0 = c}): above it the sulphides have oxidised and the copper
     *  is leached away, leaving an iron-stained cap, with a few green oxide pockets at its foot; just under the table the
     *  leached copper comes back down and is laid as a rich enrichment blanket; under that the primary ore, in veinlets.
     *  Outside the shell lies a halo of pyrite. {@code p0} is the primary grade. */
    private Deposits.Part porphyry(int bx,int by,int bz) {
        double dy=y-by;if(dy<0||dy>b) return Deposits.Part.NONE;
        double dx=bx+.5-fx,dz=bz+.5-fz,t=dy/b;
        double r=a*(1-.3*t)*(1+.12*Noise.value(seed^0x9041L,bx/13.0,by/17.0,bz/13.0));
        double d=Math.sqrt(dx*dx+dz*dz),rel=d/r;
        if(rel>1.32) return Deposits.Part.NONE;
        double table=c;
        if(rel<.36) return dy>=0?Deposits.Part.GANGUE:Deposits.Part.NONE;
        if(rel<.94) {
            if(dy<table) {
                if(dy>table-6&&hash(seed^0x9042L,bx,by,bz)<.03) return Deposits.Part.SUPERGENE;
                return hash(seed^0x9043L,bx,by,bz)<.65?Deposits.Part.CAP:Deposits.Part.NONE;
            }
            if(dy<table+5) return hash(seed^0x9044L,bx,by,bz)<.7?Deposits.Part.ORE:Deposits.Part.GANGUE;
            boolean vein=Math.abs(Noise.value(seed^0x9045L,bx/6.5,by/6.5,bz/6.5))<.11&&Math.abs(Noise.value(seed^0x9046L,bx/6.5,by/6.5,bz/6.5))<.11+p0;
            return vein?(hash(seed^0x9047L,bx,by,bz)<.8?Deposits.Part.ORE:Deposits.Part.GANGUE):Deposits.Part.NONE;
        }
        return dy>=0&&hash(seed^0x9048L,bx,by,bz)<.2?Deposits.Part.HALO:Deposits.Part.NONE;
    }

    /** A LODE: orogenic gold, a set of {@code p0} steeply dipping quartz veins roughly parallel to the strike, {@code p1}
     *  blocks apart, each a plate of vein quartz a block or two thick that wanders and swells, with the gold in "shoots" that
     *  plunge down it, at the lode's own {@code p3} share. An epithermal vein is the same plate, single and nearer the surface. */
    /** How far under the gold threshold of a shoot the second ore's band reaches [proposal]. */
    static final double SECOND_BAND=.16;
    /** The share of the gaps of a coal seam that hold amber [proposal]. */
    static final double AMBER_SHARE=.2;
    private Deposits.Part lode(int bx,int by,int bz) {
        double dy=y-by;if(dy<-2||dy>b) return Deposits.Part.NONE;
        double dx=bx+.5-fx,dz=bz+.5-fz,u=dx*cos+dz*sin,v=-dx*sin+dz*cos;
        int n=(int)p0;
        for(int k=0;k<n;k++) {
            long sk=seed+k*0x9E3779B97F4A7C15L;
            double h=Noise.unit(sk),h2=Noise.unit(sk^0x77L);
            double len=a*(.5+.5*h);if(Math.abs(u)>len) continue;
            double depth=b*(.55+.45*h2);if(dy>depth) continue;
            double off=veinOffset(k);
            double vv=v-off-p2*dy+1.7*Noise.value(sk,u/17,by/19.0,0);
            double w=c*(.55+.9*(.5+.5*Noise.value(sk^0x5L,u/11,by/13.0,0)));
            if(Math.abs(vv)>w*.5) continue;
            double shoot=Noise.value(sk^0x9L,(u+by*.6)/7,by/5.0,0);
            if(shoot>.45-p3) return Deposits.Part.ORE;
            // NO-4: where the type carries a second ore (silver in an epithermal vein), the cells of quartz and calcite just short of a gold
            // shoot hold it. A cell that is ORE stays ORE: silver halos the gold, it never takes it.
            return type.second!=null&&shoot>.45-p3-SECOND_BAND?Deposits.Part.SECOND:Deposits.Part.GANGUE;
        }
        return Deposits.Part.NONE;
    }

    /** A STOCKWORK: a body of rock cut by a dense network of crossing veinlets, where hot water rose through a fractured vent
     *  and left cinnabar. The network is the curves where two noise sheets cross, so it branches and joins and is nobody's
     *  tidy grid; the redstone is in the veinlets and the cinnabar they are made of is the rest. */
    private Deposits.Part stockwork(int bx,int by,int bz) {
        double dy=y-by;if(dy<0||dy>b) return Deposits.Part.NONE;
        double dx=bx+.5-fx,dz=bz+.5-fz,t=dy/b;
        double r=a*(1-.4*t)*(1+.18*Noise.value(seed^0x57A1L,bx/11.0,by/15.0,bz/11.0));
        if(dx*dx+dz*dz>r*r) return Deposits.Part.NONE;
        double n1=Noise.value(seed^0x57A2L,bx/6.0,by/6.0,bz/6.0),n2=Noise.value(seed^0x57A3L,bx/6.0,by/6.0,bz/6.0);
        double w=c;
        if(Math.abs(n1)>w||Math.abs(n2)>w*1.15) return Deposits.Part.NONE;
        return hash(seed^0x57A4L,bx,by,bz)<.5?Deposits.Part.ORE:Deposits.Part.GANGUE;
    }

    /** A DIKE: a pegmatite sheet, coarse granite a few blocks thick, steeply dipping, with the beryl at its walls where it met
     *  the country rock. The emerald is a selvage, a block or two either side of the dike, in clusters at {@code p3}. */
    private Deposits.Part dike(int bx,int by,int bz) {
        double dy=y-by;if(dy<-2||dy>b) return Deposits.Part.NONE;
        double dx=bx+.5-fx,dz=bz+.5-fz,u=dx*cos+dz*sin,v=-dx*sin+dz*cos;
        if(Math.abs(u)>a*(1-.45*dy/b)) return Deposits.Part.NONE;
        double vv=v-p2*dy+1.5*Noise.value(seed,u/15,by/17.0,0);
        double w=c*(.6+.8*(.5+.5*Noise.value(seed^0x4L,u/13,by/11.0,0)));
        double d=Math.abs(vv);
        if(d<w*.5) return Deposits.Part.GANGUE;
        if(d<w*.5+1.8&&cluster(seed^0xE3E2L,bx,by,bz)<p3*2&&hash(seed^0xE3E3L,bx,by,bz)<.5) return Deposits.Part.ORE;
        return Deposits.Part.NONE;
    }

    /** The same body {@code dx} and {@code dz} blocks over. */
    public Deposit shifted(int dx,int dz) {
        return new Deposit(type,seed,x+dx,z+dz,y,a,b,c,phi,p0,p1,p2,p3,promoted,anchor,bed,province);
    }

    @Override public String toString() {
        return String.format(java.util.Locale.ROOT,"%s at %.0f,%.0f y %.0f (%s)",type.name().toLowerCase(java.util.Locale.ROOT),x,z,y,promoted?"promoted":anchor?"guaranteed":"natural");
    }
}
