package org.realisticworldgen.planet;

import java.lang.ref.SoftReference;
import java.util.*;

/** R213. Halite salt caves: the natural grottoes in the rock salt of Wieliczka, and the salt caves of Mount Sedom and of the
 *  Namakdan dome on Qeshm, on the Persian Gulf's sabkha coast. Galleries and chambers dissolved in bedded rock salt, walls
 *  and floors of pale crystalline halite banded by thin partings of grey clay and anhydrite, with salt stalactites and
 *  flowstone where brine seeps, brine pools on the floors behind rims of salt crust, pillars of salt left standing and
 *  growths of cubic halite crystals.
 *
 *  THE CAUSE. Rock salt is laid down where a closed basin or a sheltered coast dries, and it survives at shallow depth only
 *  where the climate stays dry, because in a wet one ground water dissolves it away entirely. What little water does reach
 *  it, a flash flood sinking through the crust or a brine that creeps along a clay parting, dissolves galleries along the
 *  beds and leaves the salt it carried as crusts, drips and pools. So a cave needs, one clause each, what the model already
 *  lays at the surface:
 *  <ul>
 *  <li>EVAPORITE COUNTRY: the ground over it is a salt flat ({@link SubBiomes#saltFlat}, the arid, unfrozen evaporite basin)
 *      or a sabkha's dry crust (the column's own clauses of {@link Sabkhas#holds}; see {@link #crust}), the two places the model lays halite at the surface. The galleries
 *      are walked under that crust and a chamber opens only where the crust around it is broad, so the ground over the cave
 *      and the rock round it tell the same story;</li>
 *  <li>COLD, NOT HOT: never over the selenite chambers' heat, geothermal heat ({@link SulfurFlats#heat}) over their bar in the venting half
 *      of the {@link Fumaroles} district field. A hot brine under evaporite grows the selenite chambers of R209 instead;</li>
 *  <li>SHALLOW: its roof at least {@link #ROOF_MIN} blocks under the ground over every column it opens, which is the ceiling
 *      that keeps the salt crust above whole, and its floor never more than {@link #DEPTH_MAX} under it, the least depth a
 *      selenite chamber's roof lies at, so the two kinds never share a depth.</li>
 *  </ul>
 *  Evaporite country cells join into districts; each district holds caves in proportion to its area, at points drawn from it
 *  where the crust is found, kept only where the whole cave stands under dry crust, off wetlands, channels and cave rivers,
 *  clear of every crystal chamber and of other salt caves.
 *
 *  THE FORM. A main gallery walked under the crust along the strike of the beds, turning to stay under it, with side
 *  galleries leaving it; one to three chambers where the crust is broad, at the gallery's middle and its branches' ends. The
 *  floors and roofs follow the salt beds, which dip gently and sag and swell, so a gallery climbs and falls with them and
 *  steps down a bed here and there; each wall swells and pinches on its own; the section is flat-roofed along a bed and
 *  undercut at the floor by the notch a standing brine dissolves; the roof has fallen in patches onto heaps of breakdown;
 *  pillars of salt stand in the chambers, waisted between floor and roof. The rock round it is halite in beds two to six
 *  blocks thick parted by a block of clay or anhydrite that pinches out here and there ({@link Cave#host}).
 *
 *  THE BLOCKS. Everything is decided once per cave into a byte volume ({@link Cave#code}), built the first time the biome
 *  source or the generator touches the cave and held softly, since a pure function of position can be built again; the
 *  generator copies the cave's codes into each chunk it touches, so a chunk costs a byte read per block of the cave it holds
 *  and no model scan. Not terrain: nothing here moves a column the sampler returns. Built lazily ({@link PlanetModel#saltCaves}). */
public final class SaltCaves {
    /** Blocks of rock at least between the highest block a cave opens and the ground over that column. */
    public static final int ROOF_MIN=12;
    /** The biome claims a block only this far under its own column's ground; under {@link #ROOF_MIN} by the few blocks a quart's
     *  corner column can differ from the columns the siting read. */
    public static final int CLAIM_DEPTH=8;
    /** The most rock over any floor a cave opens: a selenite chamber's roof lies at least this deep. */
    public static final int DEPTH_MAX=CrystalCaves.ROOF_MIN;
    /** Blocks of rock round the cave that are laid as its bedded salt. */
    public static final int SHELL=3;
    /** Geothermal heat a cave's ground must stay under: the selenite caves' bar. */
    static final double HEAT_BAR=CrystalCaves.HEAT_BAR,DISTRICT_BAR=CrystalCaves.DISTRICT_BAR;
    /** Least distance between two caves' seed points, in blocks. */
    static final double SPACING=640;
    /** Caves per square kilometre of evaporite country, the most a district holds, cell draws per cave and forms tried per point. */
    static final double DENSITY=.15;
    static final int PER_DISTRICT=3,CELLS_TRIED=6,POINTS=6,FORMS=3;
    /** Share of the columns a cave opens under that must be crust. */
    public static final double CRUST_SHARE=.7;
    /** Blocks a gallery walk steps. */
    static final double STEP=3;
    /** Height of the notch a standing brine dissolves into the foot of a wall, and how far it reaches back, as a share of the width. */
    static final double NOTCH=1.7,NOTCH_REACH=.2;
    private static final long SALT=0x5A17CA7EL;
    private static final int BIN=64;

    /** The evaporite country over a cave: an arid basin's salt flat or a hot coast's sabkha. */
    public enum Country {SALT_FLAT,SABKHA}

    /** What the generator lays at one block of a cave. {@code SHELL} lays the bedded salt over whatever solid or fluid the world
     *  had but leaves a noise cave's air open, which is the way in; {@code ROCK} is bedded salt whatever was there, laid under
     *  water and behind whatever hangs or stands; {@code RIM}, {@code FLOWSTONE} and {@code BREAKDOWN} are halite whatever was
     *  there: a pool's crusted rim, the crust a seep lays down a wall, and fallen roof. */
    public enum Block {KEEP,AIR,SHELL,ROCK,CRUST,RIM,FLOWSTONE,BREAKDOWN,WATER,
        STALACTITE_BASE,STALACTITE_TIP,STALAGMITE_BASE,STALAGMITE_TIP,
        CLUSTER_UP,CLUSTER_DOWN,CLUSTER_NORTH,CLUSTER_SOUTH,CLUSTER_WEST,CLUSTER_EAST,CLUSTER_WET;
        /** Inside the cave: its air, its brine and what grows in them. */
        public boolean interior() {return this==AIR||this==WATER||ordinal()>=STALACTITE_BASE.ordinal();}
        public boolean speleothem() {return ordinal()>=STALACTITE_BASE.ordinal()&&ordinal()<=STALAGMITE_TIP.ordinal();}
        public boolean hangs() {return this==STALACTITE_BASE||this==STALACTITE_TIP;}
        public boolean cluster() {return ordinal()>=CLUSTER_UP.ordinal();}
        /** Halite laid whatever the world had: rim, flowstone and breakdown. */
        public boolean salt() {return this==CRUST||this==RIM||this==FLOWSTONE||this==BREAKDOWN;}
        /** Solid whatever the world had. */
        public boolean held() {return this==ROCK||salt();}
        /** Brine: open water and the crystals standing in it. */
        public boolean brine() {return this==WATER||this==CLUSTER_WET;}
    }
    private static final Block[] CODES=Block.values();
    /** The rock of a cave's beds at a block: halite, or a parting of grey clay or of anhydrite. */
    public enum Host {HALITE,CLAY,ANHYDRITE}

    /** A gallery: a walked polyline under the crust, its walls swelling and pinching, its free ends pinching to a crawl. */
    public static final class Gallery {
        final double[] px,pz;
        public final double length,width,height;
        final boolean startFree;
        final double[] ampW=new double[4],freqW=new double[4],phaseW=new double[4];
        final double ampH,freqH,phaseH,endA,endB;
        final double[] stepAt,stepDrop;
        Gallery(List<double[]> points,boolean startFree,Random rng,double scale) {
            int n=points.size();px=new double[n];pz=new double[n];
            for(int i=0;i<n;i++) {px[i]=points.get(i)[0];pz[i]=points.get(i)[1];}
            double total=0;for(int i=1;i<n;i++) total+=Math.hypot(px[i]-px[i-1],pz[i]-pz[i-1]);
            length=total;this.startFree=startFree;
            width=(1.9+1.3*rng.nextDouble())*scale;height=(4+2.6*rng.nextDouble())*Math.sqrt(scale);
            // Each wall on its own: the first two terms swing the left wall, the last two the right.
            for(int k=0;k<4;k++) {
                ampW[k]=(.16+.18*rng.nextDouble())/(1+k%2);freqW[k]=(1+k%2)*2*Math.PI/(26+30*rng.nextDouble());phaseW[k]=rng.nextDouble()*2*Math.PI;
            }
            ampH=.1+.12*rng.nextDouble();freqH=2*Math.PI/(30+40*rng.nextDouble());phaseH=rng.nextDouble()*2*Math.PI;
            endA=5+7*rng.nextDouble();endB=5+7*rng.nextDouble();
            // Where it steps down a bed: none, one or two steps of one to three blocks.
            int steps=length<30?0:rng.nextInt(3);
            stepAt=new double[steps];stepDrop=new double[steps];
            for(int k=0;k<steps;k++) {stepAt[k]=length*(.2+.6*rng.nextDouble());stepDrop[k]=(1+2*rng.nextDouble())*(rng.nextBoolean()?1:-1);}
        }
        double taper(double s) {
            double a=startFree?.45+.55*Noise.smooth(Noise.clamp(s/endA,0,1)):1;
            return a*(.45+.55*Noise.smooth(Noise.clamp((length-s)/endB,0,1)));
        }
        /** Half-width on one side (+1 left of the walk, -1 right) at arc length s. */
        public double widthAt(double s,int side) {
            int base=side>0?0:2;double w=1+ampW[base]*Math.sin(freqW[base]*s+phaseW[base])+ampW[base+1]*Math.sin(freqW[base+1]*s+phaseW[base+1]);
            return width*Math.max(.45,w)*taper(s);
        }
        public double widthAt(double s) {return (widthAt(s,1)+widthAt(s,-1))/2;}
        public double heightAt(double s) {return height*(1+ampH*Math.sin(freqH*s+phaseH))*(.55+.45*taper(s));}
        /** The floor's offset from the bed plane at arc length s: its steps down (or up) a bed, each over a short ramp. */
        public double floorAt(double s) {
            double f=0;for(int k=0;k<stepAt.length;k++) f-=stepDrop[k]*Noise.smooth(Noise.clamp((s-stepAt[k]+3)/6,0,1));
            return f;
        }
        /** {arc length, signed distance across, distance past the nearer end} of a column. */
        public double[] frame(double bx,double bz) {
            int n=px.length-1;double best=Double.POSITIVE_INFINITY,s=0,t=0,past=0,run=0;
            for(int i=0;i<n;i++) {
                double ax=px[i],az=pz[i],ex=px[i+1]-ax,ez=pz[i+1]-az,len2=ex*ex+ez*ez,len=Math.sqrt(len2);
                double raw=((bx-ax)*ex+(bz-az)*ez)/len2,u=Noise.clamp(raw,0,1);
                double qx=ax+u*ex-bx,qz=az+u*ez-bz,d=qx*qx+qz*qz;
                if(d<best) {
                    best=d;s=run+u*len;t=(ex*(bz-az)-ez*(bx-ax))/len;
                    past=i==0&&raw<0?-raw*len:i==n-1&&raw>1?(raw-1)*len:0;
                }
                run+=len;
            }
            return new double[]{s,t,past};
        }
        /** The walk's point at arc length s. */
        public double[] point(double s) {
            double run=0;
            for(int i=0;i+1<px.length;i++) {
                double len=Math.hypot(px[i+1]-px[i],pz[i+1]-pz[i]);
                if(s<=run+len||i+2==px.length) {double u=Noise.clamp((s-run)/len,0,1);return new double[]{Noise.lerp(px[i],px[i+1],u),Noise.lerp(pz[i],pz[i+1],u)};}
                run+=len;
            }
            return new double[]{px[0],pz[0]};
        }
        public double[] tangent(double s) {
            double[] a=point(Math.max(0,s-1.5)),b=point(Math.min(length,s+1.5));
            double dx=b[0]-a[0],dz=b[1]-a[1],l=Math.max(1e-9,Math.hypot(dx,dz));
            return new double[]{dx/l,dz/l};
        }
        int vertices() {return px.length;}
    }

    /** A chamber: a lobed, elongated room about a point on a gallery, flat-roofed, with pillars of salt left standing. */
    public static final class Room {
        public final double x,z,radius,height,floor,axis,elongation;
        final double[] lobeAmp=new double[4],lobePhase=new double[4];
        /** Pillars: {x, z, radius, waist height share}. */
        final List<double[]> pillars=new ArrayList<>();
        Room(double x,double z,double radius,double axis,double floor,Random rng,double scale) {
            this.x=x;this.z=z;this.radius=radius;this.axis=axis;this.floor=floor;
            elongation=1+.6*rng.nextDouble();
            height=Math.min((8+6*rng.nextDouble())*scale,4+radius*1.1);
            for(int k=0;k<4;k++) {lobeAmp[k]=(.07+.1*rng.nextDouble())/(1+.4*k);lobePhase[k]=rng.nextDouble()*2*Math.PI;}
        }
        /** The same room with its floor set. */
        Room(Room shape,double floor) {
            x=shape.x;z=shape.z;radius=shape.radius;height=shape.height;axis=shape.axis;elongation=shape.elongation;this.floor=floor;
            System.arraycopy(shape.lobeAmp,0,lobeAmp,0,4);System.arraycopy(shape.lobePhase,0,lobePhase,0,4);
        }
        /** The column's distance from the middle as a share of the room's reach on its bearing (1 at the wall). */
        public double share(double bx,double bz) {
            double dx=bx-x,dz=bz-z,c=Math.cos(axis),s=Math.sin(axis);
            double lx=dx*c+dz*s,lz=-dx*s+dz*c;
            double theta=Math.atan2(lz,lx),lobes=1;
            for(int k=0;k<4;k++) lobes+=lobeAmp[k]*Math.cos((k+2)*theta+lobePhase[k]);
            return Math.sqrt(lx*lx/(elongation*elongation)+lz*lz)/(radius*lobes);
        }
        /** The farthest the room reaches from its middle. */
        public double reach() {double l=1;for(double a:lobeAmp) l+=a;return radius*elongation*l;}
        public int pillars() {return pillars.size();}
    }

    /** One cave: galleries and chambers under one stretch of crust, in one set of salt beds. */
    public static final class Cave {
        public final int id,face;
        public final Country country;
        /** The seed point under the crust, the bed plane's reference height there, and the heat the ground carries. */
        public final double x,z,base,heat,structureY,strikeX,strikeZ;
        /** Share of the columns the cave opens under that are crust, and the least rock over any of its roofs and the most over
         *  any of its floors, as the siting read them. */
        public final double crust;
        public final long seed;
        public final List<Gallery> galleries;
        public final List<Room> rooms;
        final double dipX,dipZ;
        final double[] bedStart;final byte[] parting;
        public final int minX,maxX,minY,maxY,minZ,maxZ;
        private volatile SoftReference<Volume> volume;
        Cave(int id,int face,Country country,double x,double z,double base,double heat,double crust,long seed,double structureY,
             double strikeX,double strikeZ,double dipX,double dipZ,
             List<Gallery> galleries,List<Room> rooms,double lowRel,double highRel) {
            this.id=id;this.face=face;this.country=country;this.x=x;this.z=z;this.base=base;this.heat=heat;this.crust=crust;this.seed=seed;
            this.structureY=structureY;this.strikeX=strikeX;this.strikeZ=strikeZ;
            this.dipX=dipX;this.dipZ=dipZ;this.galleries=List.copyOf(galleries);this.rooms=List.copyOf(rooms);
            // The beds: halite two to six blocks thick, most parted from the next by a block of clay or anhydrite.
            Random rng=new Random(seed^0xBEDL);
            int count=96;bedStart=new double[count+1];parting=new byte[count];
            double at=-200;
            for(int k=0;k<count;k++) {
                bedStart[k]=at;
                double roll=rng.nextDouble();
                parting[k]=(byte)(roll<.55?Host.CLAY.ordinal():roll<.75?Host.ANHYDRITE.ordinal():Host.HALITE.ordinal());
                at+=(parting[k]!=Host.HALITE.ordinal()?1:0)+2+3*Math.pow(rng.nextDouble(),1.3);
            }
            bedStart[count]=at;
            double lx=Double.POSITIVE_INFINITY,hx=Double.NEGATIVE_INFINITY,lz=Double.POSITIVE_INFINITY,hz=Double.NEGATIVE_INFINITY;
            for(var g:galleries) {
                double side=g.width*1.6+SHELL+3;
                for(int i=0;i<g.vertices();i++) {lx=Math.min(lx,g.px[i]-side);hx=Math.max(hx,g.px[i]+side);lz=Math.min(lz,g.pz[i]-side);hz=Math.max(hz,g.pz[i]+side);}
            }
            for(var r:rooms) {double side=r.reach()+SHELL+3;lx=Math.min(lx,r.x-side);hx=Math.max(hx,r.x+side);lz=Math.min(lz,r.z-side);hz=Math.max(hz,r.z+side);}
            minX=(int)Math.floor(lx);maxX=(int)Math.ceil(hx);minZ=(int)Math.floor(lz);maxZ=(int)Math.ceil(hz);
            minY=(int)Math.floor(base+lowRel-4-SHELL);maxY=(int)Math.ceil(base+highRel+SHELL+1);
        }
        /** The bed plane's offset from {@link #base} at a column: the regional dip, sagging and swelling over a few dozen blocks. */
        public double bed(double bx,double bz) {
            double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
            return dipX*(bx-x)+dipZ*(bz-z)+1.1*Noise.value(seed^0xBE1L,rx/57,0,rz/57)+.45*Noise.value(seed^0xBE2L,rz/17,0,rx/17);
        }
        /** The rock of the beds at a block. Beds are counted up the bed plane, so a parting is one block thick and dips and sags
         *  with the beds, and a parting pinches out where its lens ends. */
        public Host host(int bx,int y,int bz) {
            double l=y+.5-base-bed(bx+.5,bz+.5);
            int lo=0,hi=bedStart.length-1;
            if(l<bedStart[0]||l>=bedStart[hi]) return Host.HALITE;
            while(hi-lo>1) {int mid=(lo+hi)>>>1;if(bedStart[mid]<=l) lo=mid;else hi=mid;}
            if(parting[lo]==Host.HALITE.ordinal()||l-bedStart[lo]>=1) return Host.HALITE;
            double rx=bx*.6-bz*.8,rz=bx*.8+bz*.6;
            if(Noise.value(seed^0xBA7L^lo*0x9E3779B97F4A7C15L,rx/31,lo*.37,rz/31)<-.55) return Host.HALITE;
            return Host.values()[parting[lo]];
        }
        /** How far a wall stands out into the cave at a block, in blocks, by the bed it is in: brine dissolves some beds of salt
         *  faster than others, so a wall is ribbed along its beds, and the soft clay of a parting washes out of it as a groove.
         *  Negative where the wall is cut back. */
        double recess(double l) {
            int lo=0,hi=bedStart.length-1;
            if(l<bedStart[0]||l>=bedStart[hi]) return 0;
            while(hi-lo>1) {int mid=(lo+hi)>>>1;if(bedStart[mid]<=l) lo=mid;else hi=mid;}
            double rib=(Noise.unit(seed^0x41BL^lo*0x9E3779B97F4A7C15L)-.5)*.7;
            if(parting[lo]!=Host.HALITE.ordinal()&&l-bedStart[lo]<1) rib-=.6;
            return rib;
        }
        public boolean contains(int bx,int y,int bz) {return bx>=minX&&bx<=maxX&&y>=minY&&y<=maxY&&bz>=minZ&&bz<=maxZ;}
        /** What the generator lays at a block; {@link Block#KEEP} outside the cave's box. */
        public Block code(int bx,int y,int bz) {
            if(!contains(bx,y,bz)) return Block.KEEP;
            return volume().code(bx,y,bz);
        }
        /** Total length of the galleries. */
        public double galleryLength() {double l=0;for(var g:galleries) l+=g.length;return l;}
        public Volume volume() {
            var ref=volume;Volume v=ref==null?null:ref.get();
            if(v==null) synchronized(this) {
                ref=volume;v=ref==null?null:ref.get();
                if(v==null) {v=new Volume(this);volume=new SoftReference<>(v);}
            }
            return v;
        }
        /** The brine a standing pool dissolves the notch at: rough floor noise shared by the siting and the volume. */
        double floorNoise(int bx,int bz) {
            double rx=bx*.8+bz*.6,rz=bz*.8-bx*.6;
            return .35*Noise.value(seed^0xF100L,rx/4.7,0,rz/4.7)+.2*Noise.value(seed^0xF101L,rz/11.3,0,rx/11.3);
        }
        /** How far the roof has fallen in over a column, 0 to 2.2 blocks: patches of breakdown scar. */
        double pocket(int bx,int bz) {
            double rx=bx*.6+bz*.8,rz=bz*.6-bx*.8;
            double n=Noise.value(seed^0x9C7L,rx/9.3,0,rz/9.3)+.35*Noise.value(seed^0x9C8L,rz/3.4,0,rx/3.4);
            return Noise.clamp((n-.38)*3,0,2.2);
        }
        /** Where brine seeps: clustered, so drips and crusts gather in reaches of the cave and leave others dry. */
        double seep(int bx,int y,int bz) {
            double rx=bx*.8-bz*.6,rz=bx*.6+bz*.8;
            return Noise.smooth(Noise.clamp(.45+1.3*Noise.value(seed^0x5EE9L,rx/13,y/6.0,rz/13),0,1));
        }
    }

    /** A cave resolved to one code per block, with what was laid in it. */
    public static final class Volume {
        final int nx,ny,nz,minX,minY,minZ;
        final byte[] codes;
        /** Blocks of open air, brine, flowstone, breakdown and rim; stalactite and stalagmite blocks and how many of each;
         *  clusters; pools; pillars; and host rock blocks against the air that are partings, of all host rock against it. */
        public final long air,water,flowstone,breakdown,rim,stalactiteBlocks,stalagmiteBlocks,clusters,wallBlocks,partingWall;
        public final int pools,stalactites,stalagmites,pillars,flows,deepestPool;
        private final Cave cave;
        int index(int bx,int y,int bz) {return ((y-minY)*nz+(bz-minZ))*nx+(bx-minX);}
        public Block code(int bx,int y,int bz) {
            int x=bx-minX,yy=y-minY,z=bz-minZ;
            if(x<0||yy<0||z<0||x>=nx||yy>=ny||z>=nz) return Block.KEEP;
            return CODES[codes[(yy*nz+z)*nx+x]];
        }
        private static final byte KEEP_CODE=0,AIR_CODE=(byte)Block.AIR.ordinal(),SHELL_CODE=(byte)Block.SHELL.ordinal(),WATER_CODE=(byte)Block.WATER.ordinal();
        private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
        private byte get(int x,int y,int z) {return x<0||y<0||z<0||x>=nx||y>=ny||z>=nz?0:codes[(y*nz+z)*nx+x];}
        private Block at(int x,int y,int z) {return CODES[get(x,y,z)];}
        private void put(int x,int y,int z,Block b) {if(x>=0&&y>=0&&z>=0&&x<nx&&y<ny&&z<nz) codes[(y*nz+z)*nx+x]=(byte)b.ordinal();}
        private boolean isAir(int x,int y,int z) {return get(x,y,z)==AIR_CODE;}
        /** Rock as the cave's codes know it: untouched ground, shell or held rock and salt. */
        private boolean solid(int x,int y,int z) {Block b=at(x,y,z);return b==Block.KEEP||b==Block.SHELL||b.held();}
        /** Rock behind whatever is laid against it: shell or untouched ground becomes rock whatever the world had there. */
        private void hold(int x,int y,int z) {
            if(x<0||y<0||z<0||x>=nx||y>=ny||z>=nz) return;
            byte b=get(x,y,z);
            if(b==SHELL_CODE||b==KEEP_CODE) put(x,y,z,Block.ROCK);
        }
        private double roll(int x,int y,int z,long salt) {
            return Noise.unit(Noise.mix(cave.seed^salt^((long)(minX+x)*0x9E3779B97F4A7C15L)^((long)(minY+y)*0xC2B2AE3D27D4EB4FL)^((long)(minZ+z)*0x632BE59BD9B4E019L)));
        }

        Volume(Cave c) {
            cave=c;
            minX=c.minX;minY=c.minY;minZ=c.minZ;nx=c.maxX-c.minX+1;ny=c.maxY-c.minY+1;nz=c.maxZ-c.minZ+1;
            codes=new byte[nx*ny*nz];
            float[] roomShare=new float[nx*nz];Arrays.fill(roomShare,9);
            int[] owner=new int[nx*nz];Arrays.fill(owner,-1);
            // 1. The open cave: the union of its galleries and chambers, less its pillars.
            int elements=c.galleries.size()+c.rooms.size();
            double[] floorBase=new double[elements],height=new double[elements],width=new double[elements],share=new double[elements];boolean[] room=new boolean[elements];
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                int bx=minX+x,bz=minZ+z;double cx=bx+.5,cz=bz+.5;
                int live=0;double bed=c.base+c.bed(cx,cz);
                for(var g:c.galleries) {
                    double[] frame=g.frame(cx,cz);
                    double s=frame[0],w=g.widthAt(s,frame[1]>=0?1:-1);
                    double u=(Math.abs(frame[1])+frame[2]*1.8)/Math.max(.6,w);
                    if(u>1+NOTCH_REACH+.35) continue;
                    floorBase[live]=bed+g.floorAt(s);height[live]=g.heightAt(s);width[live]=w;share[live]=u;room[live]=false;live++;
                }
                for(int k=0;k<c.rooms.size();k++) {
                    var r=c.rooms.get(k);double u=r.share(cx,cz);
                    if(u<roomShare[z*nx+x]) {roomShare[z*nx+x]=(float)u;owner[z*nx+x]=k;}
                    if(u>1+NOTCH_REACH+.35) continue;
                    floorBase[live]=bed+r.floor;height[live]=r.height;width[live]=r.radius;share[live]=u;room[live]=true;live++;
                }
                if(live==0) continue;
                double noise=c.floorNoise(bx,bz),pocket=c.pocket(bx,bz);
                for(int y=0;y<ny;y++) {
                    int by=minY+y;boolean open=false;
                    double rough=c.recess(by+.5-bed)+.45*Noise.value(c.seed^0x70L,(bx*.8+bz*.6)/7.5,by/6.5,(bz*.8-bx*.6)/7.5)+.07*Noise.value(c.seed^0x71L,bx/2.3,by/3.1,bz/2.3);
                    for(int e=0;e<live&&!open;e++) open=opens(room[e],share[e],width[e],height[e],floorBase[e],noise,pocket,rough,by);
                    if(open&&owner[z*nx+x]>=0&&roomShare[z*nx+x]<1) open=!pillar(c.rooms.get(owner[z*nx+x]),cx,cz,by,c);
                    if(open) codes[(y*nz+z)*nx+x]=AIR_CODE;
                }
            }
            // 2. The shell: every block within SHELL of the air, on all 26 sides.
            for(int y=0;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                if(codes[(y*nz+z)*nx+x]!=AIR_CODE) continue;
                for(int dy=-SHELL;dy<=SHELL;dy++) for(int dz=-SHELL;dz<=SHELL;dz++) for(int dx=-SHELL;dx<=SHELL;dx++) {
                    int ax=x+dx,ay=y+dy,az=z+dz;
                    if(ax<0||ay<0||az<0||ax>=nx||ay>=ny||az>=nz) continue;
                    int j=(ay*nz+az)*nx+ax;
                    if(codes[j]==KEEP_CODE) codes[j]=SHELL_CODE;
                }
            }
            // The floor: a crust of halite over whatever the beds are there, as brine that stood and dried leaves it.
            for(int y=1;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                int i=(y*nz+z)*nx+x;
                if(codes[i]==AIR_CODE&&codes[i-nx*nz]==SHELL_CODE) codes[i-nx*nz]=(byte)Block.CRUST.ordinal();
            }
            int pillarCount=0;for(var r:c.rooms) pillarCount+=r.pillars.size();
            // 3. Breakdown: where the roof fell in, heaps of salt blocks on the floor beneath the scar.
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                double p=c.pocket(minX+x,minZ+z);
                if(p<.7||roll(x,0,z,0xB4EAL)>.55) continue;
                for(int y=1;y<ny-3;y++) {
                    if(!isAir(x,y,z)||!solid(x,y-1,z)) continue;
                    int rise=p>1.5&&roll(x,y,z,0xB4EBL)<.5?2:1;
                    if(!isAir(x,y+rise,z)||!isAir(x,y+rise+1,z)) break;
                    for(int k=0;k<rise;k++) put(x,y+k,z,Block.BREAKDOWN);
                    hold(x,y-1,z);
                    break;
                }
            }
            // 4. Brine pools in the chambers: a hollow of the floor filled level to just under the floor round it, behind a rim
            // of salt crust, crystals grown on the rim and in the brine.
            Random rng=new Random(c.seed^0xB41EL);
            int poolCount=0,deepest=0;
            for(var r:c.rooms) {
                int want=rng.nextDouble()<.9?1+(r.radius>8.5&&rng.nextBoolean()?1:0):0,laid=0;
                for(int p=0;p<want*4&&laid<want;p++) {
                    double angle=rng.nextDouble()*2*Math.PI,at=.55*Math.sqrt(rng.nextDouble());
                    double pr=2.4+3.2*rng.nextDouble();
                    double lx=Math.cos(angle)*at*r.radius*r.elongation,lz=Math.sin(angle)*at*r.radius;
                    double px=r.x+lx*Math.cos(r.axis)-lz*Math.sin(r.axis),pz=r.z+lx*Math.sin(r.axis)+lz*Math.cos(r.axis);
                    // Clear of the pillars: a pool round a pillar's foot left it standing in the brine as a post.
                    boolean clear=true;
                    for(var q:r.pillars) if(Math.hypot(q[0]-px,q[1]-pz)<pr*1.3+q[2]*2+2) clear=false;
                    if(!clear) continue;
                    double[] lobe={.12+.12*rng.nextDouble(),rng.nextDouble()*2*Math.PI,.08*rng.nextDouble(),rng.nextDouble()*2*Math.PI};
                    int d=pool(px,pz,pr,lobe,rng.nextDouble());
                    if(d>0) {poolCount++;laid++;deepest=Math.max(deepest,d);}
                }
            }
            // 5. Flowstone: where brine creeps out along a parting high on a wall, a crust of halite laid down the wall below it,
            // widening as it goes and spreading over the floor where it lands.
            var seeps=new ArrayList<int[]>();int flowCount=0;
            int[] lowest=new int[nx*nz],highest=new int[nx*nz];Arrays.fill(lowest,-1);Arrays.fill(highest,-1);
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) for(int y=0;y<ny;y++) if(isAir(x,y,z)) {if(lowest[z*nx+x]<0) lowest[z*nx+x]=y;highest[z*nx+x]=y;}
            for(int y=2;y<ny-2;y++) for(int z=1;z<nz-1;z++) for(int x=1;x<nx-1;x++) {
                if(!isAir(x,y,z)||lowest[z*nx+x]<0) continue;
                int lo=lowest[z*nx+x],hi=highest[z*nx+x];
                if(hi-lo<4) continue;
                double rise=(y-lo)/(double)(hi-lo);
                if(rise<.5||rise>.95) continue;
                int wx=0,wz=0;
                for(int[] d:SIDES) {
                    int ax=x+d[0],az=z+d[1];
                    if(solid(ax,y,az)&&c.host(minX+ax,minY+y,minZ+az)!=Host.HALITE) {wx+=d[0];wz+=d[1];}
                }
                if(wx==0&&wz==0) continue;
                if(roll(x,y,z,0xF10L)>.14*c.seep(minX+x,minY+y,minZ+z)) continue;
                boolean crowded=false;
                for(int[] o:seeps) if(Math.abs(o[0]-x)+Math.abs(o[2]-z)<9) {crowded=true;break;}
                if(crowded) continue;
                seeps.add(new int[]{x,y,z});
                if(Math.abs(wx)>=Math.abs(wz)) {wx=Integer.signum(wx);wz=0;} else {wz=Integer.signum(wz);wx=0;}
                if(flow(x,y,z,wx,wz)) flowCount++;
            }
            // 6. Salt stalactites where brine drips from the roof, in reaches where it seeps, and a stubby salt stalagmite under some.
            int stalactiteCount=0,stalagmiteCount=0;
            for(int y=1;y<ny-1;y++) for(int z=1;z<nz-1;z++) for(int x=1;x<nx-1;x++) {
                if(!isAir(x,y,z)||!solid(x,y+1,z)) continue;
                double seep=c.seep(minX+x,minY+y,minZ+z);
                if(roll(x,y,z,0x57A1L)>=.09*seep*seep) continue;
                int gap=0;
                while(y-gap-1>=0&&isAir(x,y-gap-1,z)) gap++;
                gap++;
                if(gap<3) continue;
                int len=Math.min(gap-2,1+(int)Math.floor(roll(x,y,z,0x57A2L)*roll(x,y,z,0x57A3L)*4.5));
                hold(x,y+1,z);
                for(int k=0;k<len;k++) put(x,y-k,z,k==len-1?Block.STALACTITE_TIP:Block.STALACTITE_BASE);
                stalactiteCount++;
                int floorY=y-gap;
                if(floorY<0||roll(x,y,z,0x57A4L)>=.35||!solid(x,floorY,z)) continue;
                int headroom=(y-len+1)-floorY-1;
                if(headroom<3) continue;
                int h=headroom>=5&&roll(x,y,z,0x57A5L)<.4?2:1;
                if(h==2) {put(x,floorY+1,z,Block.STALAGMITE_BASE);put(x,floorY+2,z,Block.STALAGMITE_TIP);}
                else put(x,floorY+1,z,Block.STALAGMITE_TIP);
                hold(x,floorY,z);stalagmiteCount++;
            }
            // 7. Crystals of halite: on pool rims and the floor round a pool where the brine evaporates, and on walls and roof
            // where it seeps.
            long crystals=0;
            for(int y=1;y<ny-1;y++) for(int z=1;z<nz-1;z++) for(int x=1;x<nx-1;x++) {
                Block here=at(x,y,z);
                if(here!=Block.AIR) continue;
                Block below=at(x,y-1,z);
                boolean nearBrine=false;
                for(int dz=-2;dz<=2&&!nearBrine;dz++) for(int dx=-2;dx<=2;dx++) if(at(x+dx,y-1,z+dz).brine()||at(x+dx,y,z+dz).brine()) {nearBrine=true;break;}
                double seep=c.seep(minX+x,minY+y,minZ+z);
                if(below==Block.RIM||below.held()&&nearBrine||solid(x,y-1,z)&&nearBrine) {
                    // In patches, and never beside another: a crystal on every block of a rim stood them in a row along it like a fence.
                    double patch=Noise.smooth(Noise.clamp(.35+1.6*Noise.value(c.seed^0xC1A6L,(minX+x)/4.1,(minY+y)/3.0,(minZ+z)/4.1),0,1));
                    boolean crowded=false;
                    for(int[] d:SIDES) if(at(x+d[0],y,z+d[1]).cluster()) crowded=true;
                    if(!crowded&&roll(x,y,z,0xC1A1L)<.28*patch) {put(x,y,z,Block.CLUSTER_UP);hold(x,y-1,z);crystals++;}
                    continue;
                }
                if(solid(x,y-1,z)&&roll(x,y,z,0xC1A2L)<.006*seep) {put(x,y,z,Block.CLUSTER_UP);hold(x,y-1,z);crystals++;continue;}
                if(solid(x,y+1,z)&&roll(x,y,z,0xC1A3L)<.008*seep) {put(x,y,z,Block.CLUSTER_DOWN);hold(x,y+1,z);crystals++;continue;}
                for(int[] d:SIDES) {
                    if(!solid(x+d[0],y,z+d[1])||roll(x,y,z,0xC1A4L+d[0]*3+d[1])>=.012*seep) continue;
                    Block facing=d[0]==1?Block.CLUSTER_WEST:d[0]==-1?Block.CLUSTER_EAST:d[1]==1?Block.CLUSTER_NORTH:Block.CLUSTER_SOUTH;
                    put(x,y,z,facing);hold(x+d[0],y,z+d[1]);crystals++;
                    break;
                }
            }
            // In the brine, crystals on the pool's floor at its edge, where the salt grows out of the saturated water.
            for(int y=1;y<ny-1;y++) for(int z=1;z<nz-1;z++) for(int x=1;x<nx-1;x++) {
                if(get(x,y,z)!=WATER_CODE||!solid(x,y-1,z)||at(x,y-1,z)==Block.WATER) continue;
                boolean edge=false;
                for(int[] d:SIDES) if(solid(x+d[0],y,z+d[1])) edge=true;
                boolean near=false;
                for(int[] d:SIDES) if(at(x+d[0],y,z+d[1]).cluster()) near=true;
                if(edge&&!near&&roll(x,y,z,0xC1A5L)<.2) {put(x,y,z,Block.CLUSTER_WET);crystals++;}
            }
            // 8. Watertight: every block of brine stands on and beside brine or rock the cave holds solid. A noise cave meeting the
            // shell beside a pool is closed off there by rock, and air beside it by a rim.
            for(int y=0;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                if(!at(x,y,z).brine()) continue;
                for(int[] d:new int[][]{{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,-1,0}}) {
                    int ax=x+d[0],ay=y+d[1],az=z+d[2];
                    Block b=at(ax,ay,az);
                    if(b.brine()||b.held()) continue;
                    if(b==Block.KEEP||b==Block.SHELL) put(ax,ay,az,Block.ROCK);
                    else put(ax,ay,az,d[1]<0?Block.ROCK:Block.RIM);
                }
            }
            // 9. What was laid.
            long a=0,w=0,f=0,br=0,ri=0,sb=0,gb=0,cl=0,walls=0,partings=0;
            for(int y=0;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                Block b=CODES[codes[(y*nz+z)*nx+x]];
                switch(b) {
                    case AIR -> a++;case WATER -> w++;case FLOWSTONE -> f++;case BREAKDOWN -> br++;case RIM -> ri++;
                    case STALACTITE_BASE,STALACTITE_TIP -> sb++;case STALAGMITE_BASE,STALAGMITE_TIP -> gb++;
                    default -> {if(b.cluster()) cl++;}
                }
                if(b==Block.SHELL||b==Block.ROCK) {
                    boolean faces=false;
                    for(int[] d:SIDES) if(at(x+d[0],y,z+d[1])==Block.AIR) {faces=true;break;}
                    if(faces) {walls++;if(c.host(minX+x,minY+y,minZ+z)!=Host.HALITE) partings++;}
                }
            }
            air=a;water=w;flowstone=f;breakdown=br;rim=ri;stalactiteBlocks=sb;stalagmiteBlocks=gb;clusters=cl;wallBlocks=walls;partingWall=partings;
            pools=poolCount;stalactites=stalactiteCount;stalagmites=stalagmiteCount;pillars=pillarCount;flows=flowCount;deepestPool=deepest;
        }
        /** Whether one gallery or chamber opens a block of a column: over its floor, under its roof, inside its walls or in the notch
         *  at their foot. {@code u} is the column's share of the element's half-width. */
        private static boolean opens(boolean room,double u,double w,double h,double floorBase,double noise,double pocket,double rough,int by) {
            double uu=u+rough/Math.max(1.2,w);
            double f=floorBase+(room?1.1:.55)*Math.min(1,u*u)+noise;
            double t=by+.5-f;
            if(t<0) return false;
            if(uu<1) {
                double top=h*profile(room,uu,h)+pocket*Noise.clamp((.9-uu)/.3,0,1);
                return t<top;
            }
            if(uu<1+NOTCH_REACH) return t<NOTCH*(1-(uu-1)/NOTCH_REACH);
            return false;
        }
        /** The roof's height over the floor as a share of the element's height, at share u of its half-width: flat along the bed
         *  over the middle, falling to the notch's height at the wall; a chamber flatter and broader than a gallery. */
        static double profile(boolean room,double u,double h) {
            double knee=room?.8:.55,least=Math.min(1,NOTCH/h);
            if(u<knee) return room?1-.04*u:1;
            double v=(u-knee)/(1-knee);
            return Math.max(least,Math.pow(Math.max(0,1-v*v),room?.3:.35));
        }
        /** Whether a block is in one of a chamber's pillars: waisted between floor and roof, wandering a little from level to level. */
        private static boolean pillar(Room r,double cx,double cz,int by,Cave c) {
            for(var p:r.pillars) {
                double dx=cx-p[0],dz=cz-p[1];
                if(dx*dx+dz*dz>(p[2]*2.6+2)*(p[2]*2.6+2)) continue;
                double floor=c.base+c.bed(p[0],p[1])+r.floor;
                double t=Noise.clamp((by+.5-floor)/r.height,0,1);
                double swell=1+.9*Math.pow(Math.abs(t-p[3])/Math.max(p[3],1-p[3]),2.2);
                // Its axis wanders level to level and its section is lobed, so a pillar is a dissolved remnant, never a hewn post.
                long ps=c.seed^0x911L^(long)(p[0]*31+p[1]);
                double ox=.7*Noise.value(ps,by/3.1,.5,.5),oz=.7*Noise.value(ps^0x5L,by/3.1,.5,.5);
                double qx=dx-ox,qz=dz-oz,theta=Math.atan2(qz,qx);
                double lobes=1+.22*Math.cos(2*theta+Noise.unit(ps^1)*6.28+by*.15)+.14*Math.cos(3*theta+Noise.unit(ps^2)*6.28);
                if(Math.hypot(qx,qz)<p[2]*swell*lobes) return true;
            }
            return false;
        }
        /** One brine pool centred at (px, pz), radius pr, with two lobes. Returns its deepest column in blocks, 0 if none laid. */
        private int pool(double px,double pz,double pr,double[] lobe,double deep) {
            int x0=(int)Math.floor(px-pr*1.4)-minX,x1=(int)Math.ceil(px+pr*1.4)-minX,z0=(int)Math.floor(pz-pr*1.4)-minZ,z1=(int)Math.ceil(pz+pr*1.4)-minZ;
            if(x0<2||z0<2||x1>=nx-2||z1>=nz-2) return 0;
            // The floor under each column of the pool: the lowest air block standing on rock.
            var core=new ArrayList<int[]>();var floors=new ArrayList<Integer>();
            for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
                double dx=minX+x+.5-px,dz=minZ+z+.5-pz,theta=Math.atan2(dz,dx);
                double u=Math.hypot(dx,dz)/(pr*(1+lobe[0]*Math.cos(2*theta+lobe[1])+lobe[2]*Math.cos(3*theta+lobe[3])));
                if(u>=1) continue;
                int fy=-1;
                for(int y=1;y<ny-2;y++) if(isAir(x,y,z)&&solid(x,y-1,z)) {fy=y;break;}
                if(fy<0) continue;
                core.add(new int[]{x,z,fy,(int)Math.round(1+(.8+2.4*deep)*(1-u*u))});floors.add(fy);
            }
            if(core.size()<5) return 0;
            Collections.sort(floors);
            int level=floors.get(floors.size()/2)-1;
            int deepest=0;
            var wet=new HashSet<Long>();
            for(int[] k:core) {
                int x=k[0],z=k[1],fy=k[2];
                if(fy>level+3) continue;// a pillar's foot or a wall: shore, not pool
                // The floor bumps over the level are dissolved away, and the hollow under it filled.
                for(int y=level+1;y<fy;y++) if(solid(x,y,z)) put(x,y,z,Block.AIR);
                int bottom=Math.min(fy,level-k[3]+1);
                if(bottom<1) continue;
                for(int y=bottom;y<=level;y++) put(x,y,z,Block.WATER);
                // Air over the level must stay open for a block at least, or the brine is a sealed cell.
                if(!isAir(x,level+1,z)) put(x,level+1,z,Block.AIR);
                deepest=Math.max(deepest,level-bottom+1);
                wet.add((long)x<<32|z);
            }
            if(wet.isEmpty()) return 0;
            // The rim: a crust of salt round the brine at its level and a block over it in places, where the edge evaporates.
            for(long key:wet) {
                int x=(int)(key>>>32),z=(int)key;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int ax=x+dx,az=z+dz;
                    if(wet.contains((long)ax<<32|az)) continue;
                    Block side=at(ax,level,az);
                    if(side==Block.AIR||side==Block.SHELL||side==Block.KEEP) put(ax,level,az,Block.RIM);
                    // In stretches along the edge rather than block by block: where the brine stood longest a crust has built up.
                    double stretch=Noise.value(cave.seed^0x81A2L,(minX+ax)/3.1,level*.3,(minZ+az)/3.1);
                    if(isAir(ax,level+1,az)&&isAir(ax,level+2,az)&&stretch>-.05) put(ax,level+1,az,Block.RIM);
                }
            }
            return deepest;
        }
        /** One crust of flowstone from a seep at (x, y, z) on a wall toward (wx, wz). Returns whether it laid anything. */
        private boolean flow(int x,int y,int z,int wx,int wz) {
            int tx=-wz,tz=wx,cx=x,cz=z,steps=0,laid=0;
            int widest=1+(int)Math.floor(roll(x,y,z,0xF11L)*3);
            for(int yy=y;yy>0&&steps<40;yy--,steps++) {
                if(solid(cx,yy,cz)) {cx-=wx;cz-=wz;if(solid(cx,yy,cz)) break;}
                else if(!solid(cx+wx,yy,cz+wz)) {
                    if(isAir(cx+wx,yy,cz+wz)) {cx+=wx;cz+=wz;}
                    if(!solid(cx+wx,yy,cz+wz)) break;
                }
                if(!isAir(cx,yy,cz)) break;
                boolean landed=!isAir(cx,yy-1,cz);
                int width=Math.min(widest,1+steps/4);
                for(int k=-(width-1)/2;k<=width/2;k++) {
                    int ax=cx+tx*k,az=cz+tz*k;
                    if(isAir(ax,yy,az)&&solid(ax+wx,yy,az+wz)) {put(ax,yy,az,Block.FLOWSTONE);hold(ax+wx,yy,az+wz);laid++;}
                }
                if(landed) {
                    // The apron over the floor where it lands, a block of crust.
                    int radius=Math.min(2,1+steps/10);
                    for(int dz=-radius;dz<=radius;dz++) for(int dx=-radius;dx<=radius;dx++) {
                        if(dx*dx+dz*dz>radius*radius) continue;
                        int ax=cx+dx-wx,az=cz+dz-wz;
                        if(isAir(ax,yy,az)&&solid(ax,yy-1,az)&&isAir(ax,yy+1,az)&&isAir(ax,yy+2,az)&&roll(ax,yy,az,0xF12L)<.7) {put(ax,yy,az,Block.FLOWSTONE);hold(ax,yy-1,az);laid++;}
                    }
                    break;
                }
            }
            return laid>0;
        }
    }

    private final PlanetModel model;
    private final List<Cave> caves;
    private final Map<Long,int[]> bins;
    private final String census;
    private final int districts;

    public static SaltCaves of(PlanetModel model) {return model.saltCaves();}

    SaltCaves(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;int sea=config.seaLevel();double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        // 1. Evaporite country: an arid basin's evaporite cells (the salt flat's own clauses at cell scale), and low, hot, dry
        // cells in reach of the sea (the sabkha's). Hot ground is left to the selenite chambers.
        byte[] country=new byte[grid.count];int basin=0,coast=0,cold=0;
        var heatCache=new HashMap<Integer,double[]>();
        int reach=(int)Math.clamp(Math.ceil(Math.min(Sabkhas.REACH,4*cw)/cw),1,6);
        for(int i=0;i<grid.count;i++) {
            double h=model.height(i);
            byte kind=0;
            if(model.sediment(i)==Sediment.EVAPORITE.ordinal()&&model.temperature(i)>SubBiomes.SALT_FROST&&model.moisture(i)<SubBiomes.ARID&&h>sea+1) kind=1;
            else if(h>=sea-2&&h<=sea+4&&model.moisture(i)<SubBiomes.ARID+.12&&model.temperature(i)+Math.max(0,h-sea)*PlanetModel.LAPSE_PER_METRE>Sabkhas.HOT-.1) {
                boolean near=false;
                for(int dz=-reach;dz<=reach&&!near;dz++) for(int dx=-reach;dx<=reach;dx++) if(model.height(grid.neighbor(i,dx,dz))<=sea) {near=true;break;}
                if(near) kind=2;
            }
            if(kind==0) continue;
            if(kind==1) basin++;else coast++;
            if(hot(i,heatCache)) continue;
            cold++;country[i]=kind;
        }
        // 2. Districts: connected runs of cold evaporite country.
        int[] district=new int[grid.count];Arrays.fill(district,-1);
        var members=new ArrayList<int[]>();int[] queue=new int[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(country[i]==0||district[i]>=0) continue;
            int id=members.size(),head=0,tail=0;queue[tail++]=i;district[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&country[to]!=0&&district[to]<0) {district[to]=id;queue[tail++]=to;}
                }
            }
            int[] cells=Arrays.copyOf(queue,tail);Arrays.sort(cells);members.add(cells);
        }
        record Candidate(int district,long seed) {}
        var candidates=new ArrayList<Candidate>();
        for(int d=0;d<members.size();d++) {
            int[] cells=members.get(d);
            long districtSeed=Noise.mix(model.seed^SALT^cells[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*cells.length*cellArea;
            int count=(int)Math.floor(expected)+(Noise.unit(districtSeed^1)<expected-Math.floor(expected)?1:0);
            count=Math.clamp(count,1,Math.min(PER_DISTRICT,1+cells.length/3));
            for(int n=0;n<count;n++) candidates.add(new Candidate(d,Noise.mix(districtSeed^(n+1)*0xC2B2AE3D27D4EB4FL)));
        }
        candidates.sort(Comparator.comparingLong(Candidate::seed));
        var placed=new ArrayList<Cave>();
        int[] points=new int[2];// 0 no crust at the point, 1 off the face
        int[] refused=new int[11];// see census
        var crystal=CrystalCaves.of(model);
        int held=0;var holding=new BitSet();
        for(int next=0;next<candidates.size();next++) {
            var candidate=candidates.get(next);
            // The columns the first two attempts of the next batch of candidates read, across the pool: the walk below is
            // serial, since each cave is refused beside those before it, but the ground it reads is not. Changes nothing.
            if(next%PlanetModel.BATCH==0) {
                var ahead=new java.util.ArrayList<Long>();
                for(var c:candidates.subList(next,Math.min(candidates.size(),next+PlanetModel.BATCH))) {
                    int[] within=members.get(c.district());
                    for(int attempt=0;attempt<Math.min(2,CELLS_TRIED);attempt++) {
                        long draw=Noise.mix(c.seed()^(long)(attempt+1)*0x632BE59BD9B4E019L);
                        int cell=within[(int)Math.floor(Noise.unit(draw)*within.length)],face=grid.face(cell);
                        for(int p=0;p<(country[cell]==1?POINTS:POINTS/2);p++) {
                            long pd=Noise.mix(draw^(long)(p+1)*0x9E3779B97F4A7C15L);
                            double[] at=grid.block(face,grid.x(cell)+Noise.unit(pd^2)-.5,grid.z(cell)+Noise.unit(pd^3)-.5);
                            // Match the cheap gates in the ordered walk below. Rejected coast
                            // probes need no fine terrain, even when the batch is prefetched.
                            int bx=(int)Math.floor(at[0]),bz=(int)Math.floor(at[1]);
                            if(grid.facePoint(bx+.5,bz+.5).face()!=face) continue;
                            if(country[cell]==2&&!plain(bx,bz)) continue;
                            ahead.add(PlanetModel.packColumn(bx,bz));
                        }
                    }
                }
                model.prefetch(ahead.stream().mapToLong(Long::longValue).distinct().toArray());
            }
            int[] cells=members.get(candidate.district());
            Cave found=null;
            for(int attempt=0;attempt<CELLS_TRIED&&found==null;attempt++) {
                long draw=Noise.mix(candidate.seed()^(long)(attempt+1)*0x632BE59BD9B4E019L);
                int cell=cells[(int)Math.floor(Noise.unit(draw)*cells.length)],face=grid.face(cell);
                // A coast's flat is a strip: fewer points in a coast cell, whose columns are the dearest the sampler has.
                for(int p=0;p<(country[cell]==1?POINTS:POINTS/2)&&found==null;p++) {
                    long pd=Noise.mix(draw^(long)(p+1)*0x9E3779B97F4A7C15L);
                    double[] at=grid.block(face,grid.x(cell)+Noise.unit(pd^2)-.5,grid.z(cell)+Noise.unit(pd^3)-.5);
                    int bx=(int)Math.floor(at[0]),bz=(int)Math.floor(at[1]);
                    if(grid.facePoint(bx+.5,bz+.5).face()!=face) {points[1]++;continue;}
                    // On a coast, the sabkha's plain from the coarse fields first: a column there is the dearest the sampler has, and none
                    // can be a sabkha's where the plain is nothing.
                    if(country[cell]==2&&!plain(bx,bz)) {points[0]++;continue;}
                    if(crust(model.column(bx,bz),bx,bz)==null) {points[0]++;continue;}
                    boolean crowded=false;
                    for(var o:placed) if(o.face==face&&Math.hypot(o.x-bx,o.z-bz)<SPACING) {crowded=true;break;}
                    if(crowded) {refused[8]++;continue;}
                    for(int form=0;form<FORMS&&found==null;form++) {
                        long fd=Noise.mix(pd^SALT^(long)form*0xD1B54A32D192ED03L);
                        var cave=grow(placed.size(),face,bx+.5,bz+.5,fd,1-.2*form,cell,heatCache,placed,crystal,refused);
                        if(cave!=null) found=cave;
                    }
                }
            }
            if(found!=null) {placed.add(found);if(!holding.get(candidate.district())) {holding.set(candidate.district());held++;}}
        }
        caves=List.copyOf(placed);districts=members.size();
        var building=new HashMap<Long,List<Integer>>();
        for(var c:caves)
            for(int bz=Math.floorDiv(c.minZ,BIN);bz<=Math.floorDiv(c.maxZ,BIN);bz++)
                for(int bx=Math.floorDiv(c.minX,BIN);bx<=Math.floorDiv(c.maxX,BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),kk->new ArrayList<>()).add(c.id);
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        int flats=0,sabkhas=0;for(var c:caves) if(c.country==Country.SALT_FLAT) flats++;else sabkhas++;
        census=String.format(Locale.ROOT,"%d salt caves in %d districts: %d evaporite country cells, %d arid basin, %d hot dry coast, %d of them cold, %d districts holding a cave; "
                        +"under salt flats %d, under sabkha %d; points refused: %d with no crust over them, %d off the face; "
                        +"caves refused: %d at a face edge, %d with no crust to walk, %d with no room for a chamber, %d over wet ground, %d under too little crust, "
                        +"%d too deep for the beds, %d on a crystal chamber, %d on a cave river, %d crowding another, %d over hot ground, %d without a coherent refittable bed attitude",
                caves.size(),districts,basin+coast,basin,coast,cold,held,flats,sabkhas,points[0],points[1],
                refused[0],refused[1],refused[2],refused[3],refused[4],refused[5],refused[6],refused[7],refused[8],refused[9],refused[10]);
    }

    /** The crust over a column, or null: a salt flat's floor ({@link SubBiomes#saltFlat}, the rule the biome source reads), or dry
     *  ground holding every clause of the sabkha's own ({@link Sabkhas#holds}: hot, arid, flat, low, sheltered and within reach of
     *  open sea at cell scale). Not the sabkha's last clause, the block-by-block walk from a stretch of flat to the sea's water, which
     *  tells a coast's flat from one round a lagoon cut off behind a barrier: it asks about a whole tract, and on VERY_LARGE the siting
     *  spent more than twenty minutes in it. Salt lies under both; the biome over a cave on such a lagoon's flat is its shore's. */
    Country crust(PlanetModel.Sample s,int bx,int bz) {
        int sea=model.config.seaLevel();
        if(s.height()<sea||s.channelDistance()<=1.3||Double.isFinite(s.water())&&s.water()>s.height()) return null;
        if(SubBiomes.saltFlat(model,s,bx,bz)) return Country.SALT_FLAT;
        if(Sabkhas.band(s,sea)&&Sabkhas.of(model).holds(s,bx,bz)) return Country.SABKHA;
        return null;
    }
    /** Whether a sabkha's plain can be at a column, from the coarse fields alone ({@link Sabkhas#plain}), read through the sampler's
     *  canonical face point as {@link Sabkhas#creekFloor} reads it. */
    private boolean plain(int bx,int bz) {
        var p=model.grid.facePoint(bx,bz);int face=p.face();double u=p.u(),v=p.v();
        if(model.config.topology()==PlanetConfig.Topology.CUBE) {var c=CubeProjection.canonical(face,u,v);face=c.face();u=c.u();v=c.v();}
        else if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return Sabkhas.of(model).plain(face,u,v)>0;
    }
    /** Whether the crust holds over a column. */
    private boolean crustAt(int bx,int bz) {return crust(model.column(bx,bz),bx,bz)!=null;}

    /** Walks a gallery under the crust from (x, z) along a heading for up to {@code length} blocks, turning to stay under it.
     *  Returns the points walked, the first included. */
    private List<double[]> walk(double x,double z,double heading,double length,int face,long seed) {
        var out=new ArrayList<double[]>();out.add(new double[]{x,z});
        double h=heading,walked=0;
        double[] turns={0,.35,-.35,.7,-.7,1.05,-1.05};
        while(walked<length) {
            h+=.28*Noise.value(seed^0xA1L,walked/23,.5,.5);
            boolean moved=false;
            for(double turn:turns) {
                double nh=h+turn,qx=x+STEP*Math.cos(nh),qz=z+STEP*Math.sin(nh);
                if(model.grid.facePoint(qx,qz).face()!=face||!crustAt((int)Math.floor(qx),(int)Math.floor(qz))) continue;
                // Never back over itself.
                boolean near=false;
                for(int i=0;i<out.size()-3;i++) if(Math.hypot(out.get(i)[0]-qx,out.get(i)[1]-qz)<STEP*1.5) {near=true;break;}
                if(near) continue;
                x=qx;z=qz;h=nh+(turn==0?0:-turn*.5);moved=true;break;
            }
            if(!moved) break;
            out.add(new double[]{x,z});walked+=STEP;
        }
        return out;
    }

    /** Grows a cave from a point under the crust, or returns null and counts why. */
    private Cave grow(int id,int face,double x,double z,long seed,double scale,int cell,Map<Integer,double[]> heatCache,List<Cave> placed,CrystalCaves crystal,int[] refused) {
        return grow(id,face,x,z,seed,scale,cell,heatCache,placed,crystal,refused,null,Double.NaN,0);
    }
    /** Bounded structural refit: the first form discovers its real depth; later forms rebuild from the attitude there. */
    private Cave grow(int id,int face,double x,double z,long seed,double scale,int cell,Map<Integer,double[]> heatCache,List<Cave> placed,
                      CrystalCaves crystal,int[] refused,Structure.Sample requested,double requestedY,int refits) {
        var grid=model.grid;var config=model.config;
        Random rng=new Random(seed);
        var seedColumn=model.column((int)Math.floor(x),(int)Math.floor(z));
        var here=crust(seedColumn,(int)Math.floor(x),(int)Math.floor(z));
        if(here==null) {refused[1]++;return null;}
        int at=grid.cellAt(x,z);double heat=SulfurFlats.heat(model,at,heatCache)[0];
        if(hot(at,heatCache)) {refused[9]++;return null;}
        // The gallery is seeded at the depth where its roof/section will fit under the required salt crust. Read the
        // exact block-profile structure there: brine follows the bed parting, not an unrelated regional direction field.
        double structureY=requested==null?seedColumn.top(config.seaLevel())-ROOF_MIN-6:requestedY;
        var fabric=requested==null?Structure.of(model).at(x,structureY,z):requested;
        if(!fabric.bedValid()){refused[10]++;return null;}
        double heading=Math.atan2(fabric.strikeZ(),fabric.strikeX());
        var back=walk(x,z,heading+Math.PI,(20+50*rng.nextDouble())*scale,face,seed^0xB1L);
        var fore=walk(x,z,heading,(20+50*rng.nextDouble())*scale,face,seed^0xB2L);
        var spine=new ArrayList<double[]>();
        for(int i=back.size()-1;i>=1;i--) spine.add(back.get(i));
        spine.addAll(fore);
        if((spine.size()-1)*STEP<24) {refused[1]++;return null;}
        var galleries=new ArrayList<Gallery>();
        var main=new Gallery(spine,true,rng,scale);galleries.add(main);
        int seedIndex=back.size()-1;
        // Side galleries, leaving the main one at an angle and walked on under the crust.
        int sides=rng.nextInt(4);
        var ends=new ArrayList<double[]>();// candidate chamber sites: {x, z, axis}
        for(int k=0;k<sides;k++) {
            int from=(int)Math.round(spine.size()*(.15+.7*rng.nextDouble()));
            from=Math.clamp(from,1,spine.size()-2);
            double[] p=spine.get(from),q=spine.get(from+1);
            double along=Math.atan2(q[1]-p[1],q[0]-p[0]);
            double turn=(rng.nextBoolean()?1:-1)*Math.toRadians(45+60*rng.nextDouble());
            var branch=walk(p[0],p[1],along+turn,(14+34*rng.nextDouble())*scale,face,seed^(0xB3L+k));
            if((branch.size()-1)*STEP<10) continue;
            // Clear of the main gallery's own walls before it is a branch: the first steps overlap the parent.
            var g=new Gallery(branch,false,rng,scale*(.75+.2*rng.nextDouble()));
            galleries.add(g);
            double[] end=branch.getLast(),before=branch.get(branch.size()-2);
            ends.add(new double[]{end[0],end[1],Math.atan2(end[1]-before[1],end[0]-before[0])});
        }
        // Chambers: first at the seed point, where the crust is known; then at branch ends and the main gallery's ends.
        var sites=new ArrayList<double[]>();
        double[] mid=spine.get(seedIndex),midNext=spine.get(Math.min(spine.size()-1,seedIndex+1)),midPrev=spine.get(Math.max(0,seedIndex-1));
        sites.add(new double[]{mid[0],mid[1],Math.atan2(midNext[1]-midPrev[1],midNext[0]-midPrev[0])});
        sites.addAll(ends);
        double[] e0=spine.getFirst(),e1=spine.get(1),f0=spine.getLast(),f1=spine.get(spine.size()-2);
        sites.add(new double[]{e0[0],e0[1],Math.atan2(e0[1]-e1[1],e0[0]-e1[0])});
        sites.add(new double[]{f0[0],f0[1],Math.atan2(f0[1]-f1[1],f0[0]-f1[0])});
        int wanted=1+(rng.nextDouble()<.55?1:0)+(rng.nextDouble()<.25?1:0);
        var rooms=new ArrayList<Room>();
        for(var site:sites) {
            if(rooms.size()>=wanted) break;
            double radius=(7+7*rng.nextDouble())*scale;
            Room room=null;
            while(radius>=5.5) {
                var trial=new Room(site[0],site[1],radius,site[2],0,rng,scale);
                boolean crowded=false;
                for(var o:rooms) if(Math.hypot(o.x-trial.x,o.z-trial.z)<o.reach()+trial.reach()+6) crowded=true;
                if(crowded) break;
                int n=0,ok=0;
                for(double share:new double[]{.35,.7,1}) for(int a=0;a<16;a++) {
                    double ang=a*Math.PI/8,c=Math.cos(site[2]),sn=Math.sin(site[2]);
                    double lx=Math.cos(ang)*radius*trial.elongation*share,lz=Math.sin(ang)*radius*share;
                    double qx=site[0]+lx*c-lz*sn,qz=site[1]+lx*sn+lz*c;
                    n++;
                    if(grid.facePoint(qx,qz).face()==face&&crustAt((int)Math.floor(qx),(int)Math.floor(qz))) ok++;
                }
                if(ok>=n*.75) {room=trial;break;}
                radius*=.8;
            }
            if(room!=null) rooms.add(room);
        }
        if(rooms.isEmpty()) {refused[2]++;return null;}
        // The floors: each chamber sunk a little under the gallery it opens from, where it dissolved down through a bed.
        var sunk=new ArrayList<Room>();
        for(var r:rooms) {
            double floor=main.floorAt(main.frame(r.x,r.z)[0])-(rng.nextDouble()*2.2);
            var placedRoom=new Room(r,floor);
            // Pillars: salt left standing where the span is widest, off the galleries through the chamber.
            int want=(int)Math.min(3,Math.floor(placedRoom.radius*placedRoom.radius*placedRoom.elongation/45*(.4+.8*rng.nextDouble())));
            for(int t=0;t<want*6&&placedRoom.pillars.size()<want;t++) {
                double ang=rng.nextDouble()*2*Math.PI,sh=.3+.4*rng.nextDouble();
                double c=Math.cos(placedRoom.axis),sn=Math.sin(placedRoom.axis);
                double lx=Math.cos(ang)*placedRoom.radius*placedRoom.elongation*sh,lz=Math.sin(ang)*placedRoom.radius*sh;
                double px=placedRoom.x+lx*c-lz*sn,pz=placedRoom.z+lx*sn+lz*c,pr=1.4+1.3*rng.nextDouble();
                boolean clear=true;
                for(var g:galleries) {double[] f=g.frame(px,pz);if(f[2]<=0&&Math.abs(f[1])<g.widthAt(f[0])+pr+1.5) clear=false;}
                for(var o:placedRoom.pillars) if(Math.hypot(o[0]-px,o[1]-pz)<o[2]+pr+4) clear=false;
                if(clear) placedRoom.pillars.add(new double[]{px,pz,pr,.35+.3*rng.nextDouble()});
            }
            sunk.add(placedRoom);
        }
        rooms=sunk;
        // Cave beds use the same measured attitude as their strike. Structure's dip vector points down-bed; the
        // bed-height gradient used here points up-bed.
        double dip=Math.tan(fabric.dipRadians());
        double dipX=-fabric.dipX()*dip,dipZ=-fabric.dipZ()*dip;
        // Every column the cave may open under, on a lattice: the crust over it, the ground, and how high and low the cave
        // reaches against the bed plane there.
        var probe=new Cave(id,face,here,x,z,0,heat,0,seed,structureY,fabric.strikeX(),fabric.strikeZ(),dipX,dipZ,galleries,rooms,0,0);
        if(!insideGrid(probe)) {refused[0]++;return null;}
        double least=Double.POSITIVE_INFINITY,lowRel=Double.POSITIVE_INFINITY,highRel=Double.NEGATIVE_INFINITY;
        double deepest=Double.NEGATIVE_INFINITY;
        int opened=0,crusted=0;
        var sampled=new ArrayList<double[]>();// {ground, floorRel}
        int sea=config.seaLevel();
        for(int bz=probe.minZ;bz<=probe.maxZ;bz+=3) for(int bx=probe.minX;bx<=probe.maxX;bx+=3) {
            double cx=bx+.5,cz=bz+.5,top=Double.NEGATIVE_INFINITY,bottom=Double.POSITIVE_INFINITY;
            boolean inside=false,nearby=false;
            for(var g:galleries) {
                double[] f=g.frame(cx,cz);double w=g.widthAt(f[0])*1.6+2.5;
                if(f[2]>0||Math.abs(f[1])>w+SHELL) continue;
                nearby=true;
                double bed=probe.bed(cx,cz)+g.floorAt(f[0]);
                top=Math.max(top,bed+.6+g.heightAt(f[0])+2.2+1.2);bottom=Math.min(bottom,bed-.4);
                if(Math.abs(f[1])<w-2.5) inside=true;
            }
            for(var r:rooms) {
                double u=r.share(cx,cz);
                if(u>1.25+SHELL/r.radius) continue;
                nearby=true;
                double bed=probe.bed(cx,cz)+r.floor;
                top=Math.max(top,bed+1.4+r.height+2.2+1.2);bottom=Math.min(bottom,bed-.4);
                if(u<1) inside=true;
            }
            if(!nearby) continue;
            if(grid.facePoint(cx,cz).face()!=face) {refused[0]++;return null;}
            var s=model.column(bx,bz);
            if(s.wetland()>=Wetlands.BIOME_BAR||s.height()<sea-1||inside&&s.channelDistance()<=1.3) {refused[3]++;return null;}
            // The crust share by the crust's own clauses: the whole rule held at the seed point.
            if(inside) {opened++;if(crust(s,bx,bz)!=null) crusted++;}
            least=Math.min(least,s.height()-top);
            lowRel=Math.min(lowRel,bottom);highRel=Math.max(highRel,top);
            sampled.add(new double[]{s.height(),bottom});
        }
        if(opened==0||crusted<opened*CRUST_SHARE) {refused[4]++;return null;}
        // The first form discovers the deepest admissible bed datum. A structural refit instead positions that datum
        // so the rebuilt main gallery's centre is exactly the elevation whose attitude it consumed.
        double seedArc=main.frame(x,z)[0],seedCentreRel=probe.bed(x,z)+main.floorAt(seedArc)+main.heightAt(seedArc)*.5;
        double roofBase=Math.floor(least-ROOF_MIN);
        double base=requested==null?roofBase:requestedY-seedCentreRel;
        if(base>least-ROOF_MIN+1e-9){refused[4]++;return null;}
        // The floor as deep as a brine pool may be dug into it: four blocks under the floor, and the floor's own roughness.
        for(var sm:sampled) deepest=Math.max(deepest,sm[0]-(base+sm[1]-5));
        if(deepest>DEPTH_MAX) {refused[5]++;return null;}
        // Resample at the accepted gallery's actual centre elevation. If it differs, rebuild the entire walk and bed
        // geometry from that attitude, then rerun every roof/depth/host/route check above. Two bounded refits allow the
        // accepted footprint/base to settle without turning construction into an open-ended fixed-point iteration.
        structureY=base+seedCentreRel;
        var finalFabric=Structure.of(model).at(x,structureY,z);
        double axisDot=Math.abs(finalFabric.strikeX()*fabric.strikeX()+finalFabric.strikeZ()*fabric.strikeZ());
        if(!finalFabric.bedValid()){refused[10]++;return null;}
        if(axisDot<1-1e-10||Math.abs(finalFabric.dipRadians()-fabric.dipRadians())>1e-10) {
            if(refits>=2){refused[10]++;return null;}
            return grow(id,face,x,z,seed,scale,cell,heatCache,placed,crystal,refused,finalFabric,structureY,refits+1);
        }
        dip=Math.tan(finalFabric.dipRadians());dipX=-finalFabric.dipX()*dip;dipZ=-finalFabric.dipZ()*dip;
        var cave=new Cave(id,face,here,x,z,base,heat,crusted/(double)opened,seed,structureY,finalFabric.strikeX(),finalFabric.strikeZ(),dipX,dipZ,galleries,rooms,lowRel-4,highRel);
        // Clear of every crystal chamber's box and of every cave river.
        for(var chamber:crystal.chambers())
            if(chamber.face==face&&chamber.maxX+32>=cave.minX&&chamber.minX-32<=cave.maxX&&chamber.maxZ+32>=cave.minZ&&chamber.minZ-32<=cave.maxZ) {refused[6]++;return null;}
        for(var o:placed) if(o.face==face&&o.maxX>=cave.minX&&o.minX<=cave.maxX&&o.maxZ>=cave.minZ&&o.minZ<=cave.maxZ) {refused[8]++;return null;}
        var rivers=model.caveRivers();
        for(int bz=cave.minZ;bz<=cave.maxZ;bz+=6) for(int bx=cave.minX;bx<=cave.maxX;bx+=6) {
            var river=rivers.column(bx,bz);
            if(river!=null&&river.carves()) {refused[7]++;return null;}
        }
        return cave;
    }
    /** Whether a cell carries the selenite chambers' heat: geothermal heat over their bar in the venting half of the district
     *  field, both as {@link CrystalCaves} reads them. A salt cave never forms there. */
    public boolean hot(int cell,Map<Integer,double[]> heatCache) {
        var grid=model.grid;
        return SulfurFlats.heat(model,cell,heatCache)[0]>=HEAT_BAR&&model.fumaroles.district(grid.face(cell),grid.u(cell),grid.v(cell))>=DISTRICT_BAR;
    }
    private boolean insideGrid(Cave c) {
        var grid=model.grid;
        for(double[] corner:new double[][]{{c.minX,c.minZ},{c.maxX,c.minZ},{c.minX,c.maxZ},{c.maxX,c.maxZ}}) {
            var p=grid.facePoint(corner[0],corner[1]);
            if(p.face()!=c.face) return false;
            double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
            if(gx<2||gz<2||gx>grid.n-3||gz>grid.n-3) return false;
        }
        return true;
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}

    public List<Cave> caves() {return caves;}
    public int districts() {return districts;}
    public String census() {return census;}

    /** Whether any cave's box reaches a chunk whose north-west block is (minX, minZ): the generator's per-chunk gate. */
    public boolean touches(int minX,int minZ) {return !in(minX,minZ).isEmpty();}
    /** The caves whose boxes reach a chunk whose north-west block is (minX, minZ). */
    public List<Cave> in(int minX,int minZ) {
        if(caves.isEmpty()) return List.of();
        List<Cave> out=null;
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) {
                int[] ids=bins.get(key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    var c=caves.get(id);
                    if(c.maxX<minX||c.minX>minX+15||c.maxZ<minZ||c.minZ>minZ+15) continue;
                    if(out==null) out=new ArrayList<>(1);
                    if(!out.contains(c)) out.add(c);
                }
            }
        return out==null?List.of():out;
    }
    /** What the generator lays at a block, over every cave: the first cave whose code is not KEEP. */
    public Block code(int bx,int y,int bz) {
        if(caves.isEmpty()) return Block.KEEP;
        int[] ids=bins.get(key(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN)));
        if(ids==null) return Block.KEEP;
        for(int id:ids) {
            var c=caves.get(id);
            if(!c.contains(bx,y,bz)) continue;
            var code=c.code(bx,y,bz);
            if(code!=Block.KEEP) return code;
        }
        return Block.KEEP;
    }
    /** The biome claim at a block (a quart's centre): inside a cave, its air, its brine and what grows in them. The caller bounds
     *  it under its column's ground by {@link #CLAIM_DEPTH}; the siting already holds every roof {@link #ROOF_MIN} under it. */
    public boolean claims(int bx,int y,int bz) {
        if(caves.isEmpty()) return false;
        int[] ids=bins.get(key(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN)));
        if(ids==null) return false;
        for(int id:ids) {
            var c=caves.get(id);
            if(c.contains(bx,y,bz)&&c.code(bx,y,bz).interior()) return true;
        }
        return false;
    }
}
