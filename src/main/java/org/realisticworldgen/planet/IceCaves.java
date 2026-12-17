package org.realisticworldgen.planet;

import java.lang.ref.SoftReference;
import java.util.*;

/** R210. Ice caves: the Eisriesenwelt in the Tennengebirge above Werfen, and the Dobšiná ice cave in Slovakia. Limestone caves
 *  whose first hall holds a floor of perennial ice metres thick, with frozen falls down the walls, ice columns and stalagmites,
 *  icicles and hoar frost, while the same cave further in is bare, dripping rock.
 *
 *  THE CAUSE. Cold air is dense. Where a cave's entrance lies ABOVE the hall it leads to, winter air pours down the entrance
 *  and pools in the hall, and summer air, lighter than the cold air already there, cannot displace it: the hall is a cold trap
 *  that keeps the winter all year. Water seeping through the limestone into it freezes where it comes out -- on the floor into
 *  layered ice, down the walls into frozen falls, from the roof into icicles and onto the floor beneath into ice stalagmites --
 *  and the ice stays. Beyond the sill the trap spills over, the air is the rock's own temperature, and the cave is ordinary
 *  rock. So an ice cave needs, one clause each, what the model already has:
 *  <ul>
 *  <li>CARBONATE ROCK, the rock water dissolves a cave in: the cell's stratigraphic column ({@link Lithology#sequence}) at least
 *      {@link #CARBONATE} limestone or karst wherever the cave runs, and the portal on a limestone or karst bed;</li>
 *  <li>A WINTER THAT FREEZES MOVING WATER: the model's one line for it ({@link Freezing}), read from the column's temperature at
 *      the portal and at every column of the cave's iced reach, so a cave never holds ice where a river would run open. The cold
 *      trap does not lower the line; it only keeps the winter there is;</li>
 *  <li>A DESCENDING ENTRANCE, the trap itself: a portal on a hillside, dry and off every channel, whose passage runs into the
 *      hill and DOWN to a hall lower than the portal, closed beyond by a sill the pooled air cannot spill over.</li>
 *  </ul>
 *  Cold carbonate cells (searched a little warmer than the line, for the lapse over a hillside above its cell's mean height)
 *  join into districts; each is given caves in proportion to its area, one at least once it is big enough, each at a hillside
 *  site drawn from the district by how cold its cells are, kept only where the whole cave stands under rock in carbonate
 *  country, off water, cave rivers and crystal chambers, and clear of other ice caves.
 *
 *  THE FORM. An entrance ramp (an open cut at first, then under a roof) descends at a third to seven tenths into the hill; a
 *  hall opens at its foot, its floor sinking to a basin just inside and rising to a sill at its far side; beyond the sill a
 *  narrower passage wanders on, level or climbing a little, and closes. Each wall swells and pinches on its own, the section is
 *  broad over the floor and arched over it, and nothing about it is a tube. The ice: a floor of perennial ice filling the basin
 *  to a level just under the sill (a frozen pond is level), clear on top, packed below, the oldest and deepest ice blue, drawn
 *  back from the walls in places where the rock warms it and hollowed where it sublimes; snow blown down the upper ramp where
 *  the air is wet enough to snow; a glaze of ice over the ramp's floor; frozen falls from seeps high on the walls, glazing the
 *  rock, thickening downward and fanning out over the floor; icicles in clusters from the roof, ice stalagmites under some,
 *  and columns where the two meet; hoar frost on the rock near the entrance and at the fringe where the cold air ends. All of
 *  it thins with distance from the entrance past the sill ({@link Cave#chill}), and past the fringe the cave is rock.
 *
 *  THE BLOCKS. Everything is decided once per cave into a byte volume ({@link Cave#code}), built the first time the biome
 *  source or the generator touches the cave and held softly, since a pure function of position can be built again; the
 *  generator copies the cave's codes into each chunk it touches, so a chunk costs a byte read per block of the cave it holds
 *  and no model scan. Not terrain: nothing here moves a column the sampler returns. Built lazily ({@link PlanetModel#iceCaves}). */
public final class IceCaves {
    /** Share of a cell's stratigraphic column that must be limestone or karst, wherever the cave runs. */
    public static final double CARBONATE=.5;
    /** How much warmer than the freezing line a cell's stored temperature may be and still be searched for a portal: a hillside
     *  stands above its cell's mean height and the lapse cools it. The cave itself must pass the line at every iced column. */
    static final double SEARCH_MARGIN=.15;
    /** Least height of a cell and of a portal over the sea, in blocks. */
    static final double ABOVE_SEA=4;
    /** Caves per square kilometre of cold carbonate district, and the least district area that holds one. */
    static final double DENSITY=.25,MIN_DISTRICT=.01;
    /** Cell draws per cave, and points tried in each drawn cell for a portal. */
    static final int TRIES=8,POINTS=12,FORMS=3;
    /** The slope a portal's hillside must have: a valley side or a scarp, not a plain or a cliff face. */
    static final double SLOPE_MIN=.3,SLOPE_MAX=1.6;
    /** Rock at least over the passage's highest possible ceiling, once past the open cut. */
    public static final int ROOF=5;
    /** Arc length from the portal along which the entrance may be an open cut, a doline's trench, rather than under a roof. */
    public static final double OPEN_REACH=16;
    /** The biome claims a block only this far under its own column's ground, so it never names a quart at the surface. */
    public static final int CLAIM_DEPTH=6;
    /** Blocks of rock round the cave in which fluid is turned to rock. */
    public static final int SHELL=2;
    /** Least distance between two portals, in blocks. */
    static final double SPACING=400;
    /** The spine runs this far out of the portal, over the ground the entrance was cut from. */
    static final double OUT=10;
    /** The deepest a cave's floor may reach. */
    public static final int MIN_FLOOR_Y=-40;
    /** Stored moisture at the portal over which winter snow blows down the ramp. */
    static final double SNOW_MOISTURE=.25;
    /** How far past the sill the cold reaches, at the line and at the hardest freeze. */
    static final double FADE_MIN=18,FADE_MAX=40;
    /** Pond cells this far under the ice surface are the oldest, blue ice. */
    static final int BLUE_DEPTH=4;
    /** The lowest a hall's drawn height may be brought down to fit under its hill. */
    static final double HALL_MIN=8;
    private static final long SALT=0x1CECA7E5L;
    private static final int BIN=64;

    /** What the generator lays at one block of a cave. {@code SHELL} turns fluid to rock and repaints stone as the host rock but
     *  leaves a noise cave's air open; {@code ROCK} is rock whatever was there, laid under the ice and behind everything that
     *  hangs or stands, so nothing is left on air. */
    public enum Block {KEEP,AIR,SHELL,ROCK,ICE,PACKED_ICE,BLUE_ICE,SNOW_BLOCK,SNOW,ICICLE_DOWN_TIP,ICICLE_DOWN_MIDDLE,ICICLE_DOWN_BASE,
        ICICLE_UP_TIP,ICICLE_UP_MIDDLE,ICICLE_UP_BASE,FROST;
        /** Inside the cave: its air and everything laid in it. */
        public boolean interior() {return this==AIR||ordinal()>=ICE.ordinal();}
        public boolean ice() {return this==ICE||this==PACKED_ICE||this==BLUE_ICE;}
        public boolean snow() {return this==SNOW_BLOCK||this==SNOW;}
        public boolean icicle() {return ordinal()>=ICICLE_DOWN_TIP.ordinal()&&ordinal()<=ICICLE_UP_BASE.ordinal();}
        public boolean hangs() {return ordinal()>=ICICLE_DOWN_TIP.ordinal()&&ordinal()<=ICICLE_DOWN_BASE.ordinal();}
        /** Anything frozen: ice, snow, icicles and frost. */
        public boolean frozen() {return ordinal()>=ICE.ordinal();}
        /** Rock, as the cave's codes know it. */
        public boolean solid() {return this==KEEP||this==SHELL||this==ROCK;}
    }
    /** One foot cell on an optional model-envelope route through the completed authored ice volume. KEEP and SHELL
     *  floors retain conditional native support; this is not proof of collision support in a fully composed world. */
    public record AccessCell(int x,int y,int z) {}
    private static final Block[] CODES=Block.values();

    /** One cave. {@code x, z} is its portal, {@code ground} the ground there, {@code heading} the direction it runs into the
     *  hill; {@code temperature} and {@code moisture} the portal column's climate. */
    public static final class Cave {
        public final int id,face;
        public final double x,z,heading,ground,temperature,hardness,moisture;
        public final long seed;
        private final PlanetModel model;
        /** Arc lengths of the entrance ramp, the hall and the passage beyond, and the whole. */
        public final double ramp,hall,onward,length;
        /** How far the ramp descends, the basin below its foot, the sill over the basin, and the cold's reach past the sill. */
        public final double drop,basin,sillRise,fade;
        /** Arc length the snow blows down to (0 where the air is too dry to snow). */
        public final double snowReach;
        public final double rampWidth,hallWidth,onwardWidth,rampHeight,hallHeight,onwardHeight,turn,lean,waist,endLength,endShape;
        /** The frozen pond's surface: the highest block of the ice floor. */
        public final int iceLevel;
        public final int minX,maxX,minY,maxY,minZ,maxZ;
        private final double[] keyS,keyF,keyR,px,pz,lobeAmp,lobeFreq,lobePhase;
        private final double heightAmp,heightFreq,heightPhase;
        private volatile SoftReference<Volume> volume;
        Cave(PlanetModel model,int id,int face,double x,double z,double heading,double ground,double temperature,double moisture,long seed,double scale,double hallCap) {
            this.model=model;this.id=id;this.face=face;this.x=x;this.z=z;this.heading=heading;this.ground=ground;this.temperature=temperature;
            this.moisture=moisture;this.seed=seed;hardness=Freezing.hardness(temperature);
            Random rng=new Random(seed);
            ramp=(16+20*Math.pow(rng.nextDouble(),1.2))*scale;
            double grade=.35+.35*rng.nextDouble();
            drop=ramp*grade;
            hall=(24+32*Math.pow(rng.nextDouble(),1.3))*scale;
            onward=(24+56*rng.nextDouble())*scale;
            length=ramp+hall+onward;
            // The harder the winter, the deeper the ice it has laid in the basin.
            basin=1.5+2.5*rng.nextDouble()+2*hardness;
            sillRise=basin+1.5+2*rng.nextDouble();
            fade=FADE_MIN+(FADE_MAX-FADE_MIN)*hardness*(.7+.3*rng.nextDouble());
            snowReach=moisture>=SNOW_MOISTURE?ramp*(.35+.35*rng.nextDouble()):0;
            rampWidth=2.8+1.7*rng.nextDouble();hallWidth=(8+7*rng.nextDouble())*scale;onwardWidth=2.2+1.6*rng.nextDouble();
            rampHeight=(5+2.5*rng.nextDouble())*Math.sqrt(scale);hallHeight=Math.min((13+8*rng.nextDouble())*scale,hallCap);onwardHeight=(4.5+2.5*rng.nextDouble())*Math.sqrt(scale);
            turn=(rng.nextBoolean()?1:-1)*(.25+1.1*rng.nextDouble());
            lean=(rng.nextDouble()-.5)*.4;
            waist=.25+.13*rng.nextDouble();
            endLength=10+12*rng.nextDouble();endShape=1.4+2*rng.nextDouble();
            lobeAmp=new double[6];lobeFreq=new double[6];lobePhase=new double[6];
            for(int k=0;k<6;k++) {
                int order=k%3;
                lobeAmp[k]=(.12+.18*rng.nextDouble())/(order+1);
                lobeFreq[k]=(order+1)*2*Math.PI/(40+50*rng.nextDouble());
                lobePhase[k]=rng.nextDouble()*2*Math.PI;
            }
            heightAmp=.1+.12*rng.nextDouble();heightFreq=2*Math.PI/(30+40*rng.nextDouble());heightPhase=rng.nextDouble()*2*Math.PI;
            double f0=Math.floor(ground)-1,sill=f0-drop-basin+sillRise;
            double mid=Math.max(-.5,(rng.nextDouble()-.3)*3),end=Math.max(-.5,mid+(rng.nextDouble()-.3)*3);
            keyS=new double[]{-OUT,0,ramp,ramp+(.2+.15*rng.nextDouble())*hall,ramp+hall,ramp+hall+onward*.5,length};
            keyF=new double[]{f0+OUT*.6,f0,f0-drop,f0-drop-basin,sill,sill+mid,sill+end};
            // The roof's reference: the floor without the basin. The basin is a hollow in the hall's floor, and a roof that sank
            // with it drew the hall as a U-shaped tube with the pond filling it to within a block of the ceiling.
            keyR=keyF.clone();
            keyR[3]=Noise.lerp(keyF[2],keyF[4],(keyS[3]-keyS[2])/(keyS[4]-keyS[2]));
            iceLevel=(int)Math.floor(sill-1);
            // The spine, integrated out from the portal both ways, a block at a time.
            int n=(int)Math.ceil(length+OUT),o=(int)Math.round(OUT);
            px=new double[n+1];pz=new double[n+1];
            px[o]=x;pz[o]=z;
            for(int i=o+1;i<=n;i++) {double h=headingAt(i-o-.5);px[i]=px[i-1]+Math.cos(h);pz[i]=pz[i-1]+Math.sin(h);}
            for(int i=o-1;i>=0;i--) {double h=headingAt(i-o+.5);px[i]=px[i+1]-Math.cos(h);pz[i]=pz[i+1]-Math.sin(h);}
            double side=reach()+SHELL+3;
            double lx=Double.POSITIVE_INFINITY,hx=Double.NEGATIVE_INFINITY,lz=Double.POSITIVE_INFINITY,hz=Double.NEGATIVE_INFINITY;
            for(int i=0;i<=n;i++) {lx=Math.min(lx,px[i]);hx=Math.max(hx,px[i]);lz=Math.min(lz,pz[i]);hz=Math.max(hz,pz[i]);}
            minX=(int)Math.floor(lx-side);maxX=(int)Math.ceil(hx+side);minZ=(int)Math.floor(lz-side);maxZ=(int)Math.ceil(hz+side);
            double lowest=Double.POSITIVE_INFINITY,highest=Double.NEGATIVE_INFINITY;
            for(double s=-OUT;s<=length;s+=1) {lowest=Math.min(lowest,floorAt(s));highest=Math.max(highest,ceilingAt(s)+heightAt(s)*heightAmp);}
            minY=(int)Math.floor(lowest-6-SHELL);maxY=(int)Math.ceil(highest+4+SHELL);
        }
        /** The furthest the open cave can reach from its spine, in blocks. */
        public double reach() {
            double lobes=1;
            for(int k=0;k<3;k++) lobes+=Math.max(lobeAmp[k],lobeAmp[k+3]);
            return Math.max(hallWidth,Math.max(rampWidth,onwardWidth))*lobes+Math.abs(lean)*hallHeight+3;
        }
        private double headingAt(double s) {
            double into=Noise.smooth(Noise.clamp((s-ramp)/Math.max(1,length-ramp),0,1));
            double settle=Noise.smooth(Noise.clamp(s/ramp,0,1));
            return heading+turn*into+.35*settle*Noise.value(seed^0x51L,s/38,.5,.5);
        }
        /** The arc length of the sill, where the hall's floor tops out and the cold trap ends. */
        public double sill() {return ramp+hall;}
        /** How cold the air is at arc length s, 1 in the trap from the portal to the sill, falling to 0 over {@link #fade}. */
        public double chill(double s) {
            double past=s-sill();
            return past<=0?1:1-Noise.smooth(Noise.clamp(past/fade,0,1));
        }
        /** The floor's middle height at arc length s: the ramp down from the portal, the basin, the sill and the passage beyond,
         *  eased between them. */
        public double floorAt(double s) {return eased(keyF,s);}
        /** The ceiling's middle height at arc length s: the floor without its basin, plus the section's height. */
        public double ceilingAt(double s) {return eased(keyR,s)+heightAt(s);}
        private double eased(double[] key,double s) {
            if(s<=keyS[0]) return key[0];
            for(int i=0;i+1<keyS.length;i++) if(s<=keyS[i+1]) {
                double u=(s-keyS[i])/(keyS[i+1]-keyS[i]);
                // Eased at each keypoint, but the ramp keeps a steady grade over its middle rather than a smoothstep's S.
                double e=i==1?Noise.lerp(u,Noise.smooth(u),.45):Noise.smooth(u);
                return Noise.lerp(key[i],key[i+1],e);
            }
            return key[key.length-1];
        }
        private double blendHall(double s) {return Noise.smooth(Noise.clamp((s-(ramp-6))/14,0,1));}
        private double blendOnward(double s) {return Noise.smooth(Noise.clamp((s-(sill()-8))/16,0,1));}
        /** How far the far end has closed the passage at arc length s. */
        double taper(double s) {
            double u=Noise.clamp((length-s)/endLength,0,1);
            return Math.pow(1-Math.pow(1-u,endShape),1/endShape);
        }
        /** The half-width on one side (+1 left of the spine, -1 right) at arc length s. */
        public double widthAt(double s,int side) {
            double w=Noise.lerp(Noise.lerp(rampWidth,hallWidth,blendHall(s)),onwardWidth,blendOnward(s));
            double lobes=1;int base=side>0?0:3;
            for(int k=0;k<3;k++) lobes+=lobeAmp[base+k]*Math.sin(lobeFreq[base+k]*s+lobePhase[base+k]);
            return w*Math.max(.35,lobes)*taper(s);
        }
        public double widthAt(double s) {return (widthAt(s,1)+widthAt(s,-1))/2;}
        /** The ceiling's height over the floor at arc length s. */
        public double heightAt(double s) {
            double h=Noise.lerp(Noise.lerp(rampHeight,hallHeight,blendHall(s)),onwardHeight,blendOnward(s));
            return h*(1+heightAmp*Math.sin(heightFreq*s+heightPhase))*(.5+.5*taper(s));
        }
        /** The section's half-width as a share of widthAt, at h (0 floor, 1 roof): broad over the floor, arched over it. */
        double profile(double h) {
            if(h<waist) {double u=(waist-h)/waist;return .7+.3*Math.sqrt(Math.max(0,1-u*u));}
            double u=(h-waist)/(1-waist);return Math.pow(Math.max(0,1-u*u),.55);
        }
        /** {arc length, signed distance across the spine, distance past its nearer end} of a column. */
        public double[] frame(double bx,double bz) {
            int n=px.length-1;double best=Double.POSITIVE_INFINITY,s=0,t=0,past=0;
            for(int i=0;i<n;i++) {
                double ax=px[i],az=pz[i],ex=px[i+1]-ax,ez=pz[i+1]-az,len2=ex*ex+ez*ez;
                double raw=((bx-ax)*ex+(bz-az)*ez)/len2,u=Noise.clamp(raw,0,1);
                double qx=ax+u*ex-bx,qz=az+u*ez-bz,d=qx*qx+qz*qz;
                if(d<best) {
                    best=d;s=i+u-OUT;t=(ex*(bz-az)-ez*(bx-ax))/Math.sqrt(len2);
                    past=i==0&&raw<0?-raw*Math.sqrt(len2):i==n-1&&raw>1?(raw-1)*Math.sqrt(len2):0;
                }
            }
            return new double[]{s,t,past};
        }
        /** The spine's point at arc length s. */
        public double[] spine(double s) {
            int n=px.length-1;double f=Noise.clamp(s+OUT,0,n);int i=Math.min(n-1,(int)Math.floor(f));double u=f-i;
            return new double[]{Noise.lerp(px[i],px[i+1],u),Noise.lerp(pz[i],pz[i+1],u)};
        }
        /** The spine's unit tangent at arc length s. */
        public double[] tangent(double s) {double h=headingAt(s);return new double[]{Math.cos(h),Math.sin(h)};}
        /** Whether a block is the cave's open space, before any ice is laid in it. */
        boolean open(int bx,int y,int bz,double[] frame) {
            if(frame[2]>0) return false;
            double s=frame[0],t=frame[1],mean=widthAt(s);
            if(mean<.6) return false;
            double floor=floorAt(s);
            double f=floor+.9*Noise.value(seed^0x31L,bx/6.5,0,bz/6.5)+.45*Noise.value(seed^0x32L,bx/2.6,0,bz/2.6)
                    +1.4*Math.pow(Math.min(1,Math.abs(t)/Math.max(1,mean)),2);
            double c=ceilingAt(s)-1.2*Noise.value(seed^0x33L,bx/7.5,0,bz/7.5);
            if(c-f<2.5) return false;
            double h=(y+.5-f)/(c-f);
            if(h<0||h>1) return false;
            double across=t-lean*(y+.5-f);
            int side=across>=0?1:-1;
            double rough=.8*Noise.value(seed^0x34L,bx/5.5,y/4.0,bz/5.5)+.4*Noise.value(seed^0x35L,bx/2.3,y/2.0,bz/2.3);
            return Math.abs(across)+rough<widthAt(s,side)*profile(h);
        }
        public boolean contains(int bx,int y,int bz) {return bx>=minX&&bx<=maxX&&y>=minY&&y<=maxY&&bz>=minZ&&bz<=maxZ;}
        /** What the generator lays at a block; {@link Block#KEEP} outside the cave's box. */
        public Block code(int bx,int y,int bz) {
            if(!contains(bx,y,bz)) return Block.KEEP;
            return volume().code(bx,y,bz);
        }
        /** The cave's arc length at a column (NaN off the cave). */
        public double arc(int bx,int bz) {return contains(bx,minY,bz)?volume().arc(bx,bz):Double.NaN;}
        /** The resolved volume: codes and what was laid. Build once and read many blocks through it. */
        public Volume volume() {
            var ref=volume;Volume v=ref==null?null:ref.get();
            if(v==null) synchronized(this) {
                ref=volume;v=ref==null?null:ref.get();
                if(v==null) {v=new Volume(this);volume=new SoftReference<>(v);}
            }
            return v;
        }
    }

    /** A cave resolved to one code per block, with what was laid in it. */
    public static final class Volume {
        final int nx,ny,nz,minX,minY,minZ;
        final byte[] codes;
        final float[] arcs;
        /** Whether a column's winter freezes moving water, where the cold reaches it. */
        final boolean[] cold;
        /** The model's ground block over each column the cave opens: nothing is laid above it. At the entrance the section's air
         *  reaches over the hillside, and the floor, roof and walls it finds there are the open sky over the ground, not rock. */
        final int[] ground;
        /** Blocks of open air left, of ice (pond, glaze, falls, columns and stalagmites), of the pond alone, of snow, of
         *  icicles and of frost; ice stalagmites, ice columns and frozen falls; the pond's thickest column. */
        public final long air,ice,pond,snow,icicles,frost;
        public final int stalagmites,columns,falls,thickest;
        /** Frozen blocks per ten blocks of arc from the portal. */
        public final long[] frozenByArc;
        /** Optional model-envelope route through the final authored ice volume. Empty where formations or the modeled
         *  envelope refuse it; positive routes still require native collision validation where KEEP or SHELL supplies a floor. */
        public final List<AccessCell> accessRoute;
        public final String accessRefusal;
        private final Cave cave;
        int index(int bx,int y,int bz) {return ((y-minY)*nz+(bz-minZ))*nx+(bx-minX);}
        public Block code(int bx,int y,int bz) {
            int x=bx-minX,yy=y-minY,z=bz-minZ;
            if(x<0||yy<0||z<0||x>=nx||yy>=ny||z>=nz) return Block.KEEP;
            return CODES[codes[(yy*nz+z)*nx+x]];
        }
        /** Whether the cold of the cave reaches a column and its winter freezes moving water: the only columns anything freezes in. */
        public boolean cold(int bx,int bz) {
            int x=bx-minX,z=bz-minZ;
            return x>=0&&z>=0&&x<nx&&z<nz&&cold[z*nx+x];
        }
        public double arc(int bx,int bz) {
            int x=bx-minX,z=bz-minZ;
            if(x<0||z<0||x>=nx||z>=nz) return Double.NaN;
            return arcs[z*nx+x];
        }
        private byte get(int x,int y,int z) {return x<0||y<0||z<0||x>=nx||y>=ny||z>=nz?0:codes[(y*nz+z)*nx+x];}
        private void put(int x,int y,int z,Block b) {
            if(x<0||y<0||z<0||x>=nx||y>=ny||z>=nz) return;
            int index=(y*nz+z)*nx+x;
            // Every frozen block, wherever a fall, a fan or a body reaches, stands in a column cold enough to hold it, under its
            // ground.
            if(b.frozen()&&(!cold[z*nx+x]||minY+y>ground[z*nx+x])) return;
            codes[index]=(byte)b.ordinal();
        }
        private boolean solid(int x,int y,int z) {return CODES[get(x,y,z)].solid()&&minY+y<=groundAt(x,z);}
        /** The ground over a column the cave's box holds: the model's where the cave opens, and where it does not, above any
         *  block, since rock the cave never opened beside is rock. */
        private int groundAt(int x,int z) {
            if(x<0||z<0||x>=nx||z>=nz) return Integer.MAX_VALUE;
            int g=ground[z*nx+x];
            return g==Integer.MIN_VALUE?Integer.MAX_VALUE:g;
        }
        private boolean isAir(int x,int y,int z) {return get(x,y,z)==AIR_CODE;}
        /** Rock behind whatever is laid against it: a shell block becomes rock whatever the world had there. */
        private void hold(int x,int y,int z) {
            byte b=get(x,y,z);
            if(x<0||y<0||z<0||x>=nx||y>=ny||z>=nz||minY+y>groundAt(x,z)) return;
            if(b==SHELL_CODE||b==KEEP_CODE) put(x,y,z,Block.ROCK);
        }
        private double roll(int x,int y,int z,long salt) {
            return Noise.unit(Noise.mix(cave.seed^salt^((long)(minX+x)*0x9E3779B97F4A7C15L)^((long)(minY+y)*0xC2B2AE3D27D4EB4FL)^((long)(minZ+z)*0x632BE59BD9B4E019L)));
        }
        private static final byte KEEP_CODE=0,AIR_CODE=(byte)Block.AIR.ordinal(),SHELL_CODE=(byte)Block.SHELL.ordinal();
        private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};

        Volume(Cave c) {
            cave=c;
            minX=c.minX;minY=c.minY;minZ=c.minZ;nx=c.maxX-c.minX+1;ny=c.maxY-c.minY+1;nz=c.maxZ-c.minZ+1;
            codes=new byte[nx*ny*nz];arcs=new float[nx*nz];Arrays.fill(arcs,Float.NaN);cold=new boolean[nx*nz];
            ground=new int[nx*nz];Arrays.fill(ground,Integer.MIN_VALUE);
            double reach=c.reach()+1,sill=c.sill();
            // 1. The open cave.
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                int bx=minX+x,bz=minZ+z;
                double[] frame=c.frame(bx+.5,bz+.5);
                if(frame[2]>0||Math.abs(frame[1])>reach) continue;
                arcs[z*nx+x]=(float)frame[0];
                double floor=c.floorAt(frame[0]),top=c.ceilingAt(frame[0])+3;
                boolean any=false;
                for(int y=Math.max(0,(int)Math.floor(floor-4)-minY);y<=Math.min(ny-1,(int)Math.ceil(top)-minY);y++)
                    if(c.open(bx,minY+y,bz,frame)) {codes[(y*nz+z)*nx+x]=AIR_CODE;any=true;}
                // Nothing freezes in a column whose winter does not freeze moving water, whatever the siting read along the spine:
                // one read of the model for each column the cave opens, once, when the cave is resolved. Everything frozen is laid
                // in the cave's air, so a column with none can hold nothing.
                if(any) {
                    var sample=c.model.column(bx,bz);
                    cold[z*nx+x]=c.chill(frame[0])>0&&Freezing.freezesMovingWater(sample.temperature());
                    ground[z*nx+x]=sample.top(c.model.config.seaLevel());
                }
            }
            // The ground over the ring of columns beside the ones the cave opens, which the ice, frost and icicles laid in it lean on.
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                if(ground[z*nx+x]!=Integer.MIN_VALUE) continue;
                boolean beside=false;
                for(int dz=-1;dz<=1&&!beside;dz++) for(int dx=-1;dx<=1;dx++) {
                    int ax=x+dx,az=z+dz;
                    if(ax>=0&&az>=0&&ax<nx&&az<nz&&!Double.isNaN(arcs[az*nx+ax])&&cold[az*nx+ax]) {beside=true;break;}
                }
                if(beside) ground[z*nx+x]=(int)Math.floor(c.model.column(minX+x,minZ+z).height());
            }
            // 2. The shell: every block within SHELL of the air, on all 26 sides.
            long open=0;
            for(int y=0;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                if(codes[(y*nz+z)*nx+x]!=AIR_CODE) continue;
                open++;
                for(int dy=-SHELL;dy<=SHELL;dy++) for(int dz=-SHELL;dz<=SHELL;dz++) for(int dx=-SHELL;dx<=SHELL;dx++) {
                    int ax=x+dx,ay=y+dy,az=z+dz;
                    if(ax<0||ay<0||az<0||ax>=nx||ay>=ny||az>=nz) continue;
                    int j=(ay*nz+az)*nx+ax;
                    if(codes[j]==KEEP_CODE) codes[j]=SHELL_CODE;
                }
            }
            int level=c.iceLevel-minY;
            long pondCount=0;int thick=0;
            // 3. The frozen pond: every open block of the trap at or under the ice level, from the ramp's foot to the sill.
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                double s=arcs[z*nx+x];
                if(Double.isNaN(s)||s<0||s>sill+3||!cold[z*nx+x]) continue;
                int bx=minX+x,bz=minZ+z;
                int top=-1;
                for(int y=Math.min(level,ny-1);y>=0;y--) if(codes[(y*nz+z)*nx+x]==AIR_CODE) {top=y;break;}
                if(top<0) continue;
                int bottom=top;
                while(bottom>0&&codes[((bottom-1)*nz+z)*nx+x]==AIR_CODE) bottom--;
                // Drawn back from the rock in places, where the wall warms the ice's edge, and hollowed where it sublimes: a
                // level floor, but not a plane.
                int lower=0;
                boolean wall=false;
                for(int[] d:SIDES) if(solid(x+d[0],top,z+d[1])) wall=true;
                double moat=Noise.value(c.seed^0x41L,bx/4.5,top/3.0,bz/4.5);
                if(wall&&moat>.05) lower=moat>.5?2:1;
                top=Math.max(bottom,top-lower);
                if(top-bottom+1<1) continue;
                for(int y=top;y>=bottom;y--) {
                    int depth=top-y;
                    put(x,y,z,depth==0?Block.ICE:depth>=BLUE_DEPTH?Block.BLUE_ICE:Block.PACKED_ICE);
                    pondCount++;
                }
                // Where the pond is ice right down to the floor, the floor under it is the rock it froze on.
                hold(x,bottom-1,z);
                thick=Math.max(thick,top-bottom+1);
            }
            // 4. The floor beyond the pond: snow blown down the upper ramp where the air is wet enough, a glaze of ice elsewhere
            // in the cold, patchy past the sill.
            long snowCount=0;
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                double s=arcs[z*nx+x];
                if(Double.isNaN(s)||s<1||!cold[z*nx+x]) continue;
                double chill=c.chill(s);
                if(chill<=0) continue;
                int bx=minX+x,bz=minZ+z;
                for(int y=1;y<ny-1;y++) {
                    if(codes[(y*nz+z)*nx+x]!=AIR_CODE||!solid(x,y-1,z)) continue;
                    if(s<c.snowReach) {
                        int depth=(s<c.snowReach*.45?2:1)-(Noise.value(c.seed^0x43L,bx/4.0,0,bz/4.0)<-.45?1:0);
                        if(depth<=0) continue;
                        if(depth==2&&isAir(x,y+1,z)) {put(x,y,z,Block.SNOW_BLOCK);put(x,y+1,z,Block.SNOW);snowCount+=2;}
                        else {put(x,y,z,Block.SNOW);snowCount++;}
                        hold(x,y-1,z);
                    } else {
                        double p=chill*(s<=sill?.8:.5);
                        if(.5+.5*Noise.value(c.seed^0x44L,bx/5.3,y/4.0,bz/5.3)>1-p) {put(x,y,z,Block.ICE);hold(x,y-1,z);}
                    }
                }
            }
            // 5. Frozen falls: a seep high on a wall glazes the rock below it with ice, thickening and widening downward, and
            // fans out over the floor where it lands.
            var seeps=new ArrayList<int[]>();int fallCount=0;
            for(int y=1;y<ny-1;y++) for(int z=1;z<nz-1;z++) for(int x=1;x<nx-1;x++) {
                if(codes[(y*nz+z)*nx+x]!=AIR_CODE) continue;
                double s=arcs[z*nx+x];
                if(Double.isNaN(s)||s<2||s>sill+c.fade*.5||!cold[z*nx+x]) continue;
                double rise=minY+y-c.floorAt(s),height=c.ceilingAt(s)-c.floorAt(s);
                if(rise<height*.5||rise>height*.95) continue;
                int wx=0,wz=0;
                for(int[] d:SIDES) if(solid(x+d[0],y,z+d[1])) {wx+=d[0];wz+=d[1];}
                if(wx==0&&wz==0) continue;
                if(roll(x,y,z,0xFA11L)>.012*c.chill(s)) continue;
                boolean crowded=false;
                for(int[] o:seeps) if(Math.abs(o[0]-x)+Math.abs(o[2]-z)<7) {crowded=true;break;}
                if(crowded) continue;
                if(Math.abs(wx)>=Math.abs(wz)) {wx=Integer.signum(wx);wz=0;} else {wz=Integer.signum(wz);wx=0;}
                boolean formed=fall(x,y,z,wx,wz,c);
                if(formed) {
                    seeps.add(new int[]{x,y,z});
                    fallCount++;
                }
            }
            // 6. Drips from the roof: icicles in clusters, an ice stalagmite under some, and a column where the two meet.
            long icicleCount=0;int stalagmiteCount=0,columnCount=0;
            for(int y=1;y<ny-1;y++) for(int z=1;z<nz-1;z++) for(int x=1;x<nx-1;x++) {
                if(codes[(y*nz+z)*nx+x]!=AIR_CODE||!solid(x,y+1,z)) continue;
                double s=arcs[z*nx+x];
                if(Double.isNaN(s)||s<2||!cold[z*nx+x]) continue;
                double chill=c.chill(s);
                if(chill<=0) continue;
                int bx=minX+x,by=minY+y,bz=minZ+z;
                double cluster=Noise.smooth(Noise.clamp(.35+1.4*Noise.value(c.seed^0x45L,bx/8.0,by/6.0,bz/8.0),0,1));
                double r=roll(x,y,z,0x1C1CL);
                if(r>=.12*chill*cluster) continue;
                int gap=0;
                while(y-gap-1>=0&&isAir(x,y-gap-1,z)) gap++;
                gap++;// the ceiling block itself
                if(gap<3) continue;
                int len=Math.min(gap-2,1+(int)Math.floor(roll(x,y,z,0x1C2CL)*(1+3*chill)));
                hold(x,y+1,z);
                for(int k=0;k<len;k++) put(x,y-k,z,len==1||k==len-1?Block.ICICLE_DOWN_TIP:k==0&&len>=3?Block.ICICLE_DOWN_BASE:Block.ICICLE_DOWN_MIDDLE);
                icicleCount+=len;
                // What the drip builds on the floor beneath.
                if(roll(x,y,z,0x57A6L)>=.4*chill) continue;
                int floorY=y-gap;
                if(floorY<0) continue;
                Block under=CODES[get(x,floorY,z)];
                if(!(under.solid()||under.ice()||under==Block.SNOW_BLOCK)) continue;
                int tip=y-len+1,room=tip-floorY-1;
                int hs=1+(int)Math.floor(roll(x,y,z,0x57A7L)*(1+5*chill));
                double ox=(roll(x,y,z,0xA715L)-.5)*.6,oz=(roll(x,y,z,0xA716L)-.5)*.6,girth=.5+1.1*chill*roll(x,y,z,0xA717L);
                long wobble=c.seed^((long)x*0x9E37L+z*0x7F4AL);
                // Only a low roof gives a column: over a taller gap the drip's icicle and stalagmite have not met.
                if(room<=5&&hs>=room-1) {
                    // A column: the stalactite and the stalagmite grown together, swollen at its foot and head and waisted
                    // between, never a pillar of one section.
                    for(int k=0;k<len;k++) put(x,y-k,z,Block.AIR);
                    int n=y-floorY;
                    body(x,z,floorY+1,y,k->.55+girth*(Math.pow(Math.max(0,1-(k-1.0)/(n*.45)),1.5)+.7*Math.pow(Math.max(0,1-(n-k)/(n*.35)),1.5))
                            +.35*Noise.value(wobble,k/1.7,.5,.5),ox,oz);
                    if(under.solid()) hold(x,floorY,z);
                    columnCount++;
                    icicleCount-=len;
                } else if(room>=3) {
                    hs=Math.min(hs,room-2);
                    if(hs<=1) {put(x,floorY+1,z,Block.ICICLE_UP_TIP);icicleCount++;}
                    else {
                        // An ice stalagmite: a candle of ice swelling to its foot, with drips frozen onto its sides, finished in a point.
                        int h=hs;
                        body(x,z,floorY+1,floorY+h-1,k->.45+girth*Math.pow(Math.max(0,1-(k-1.0)/h),1.6)+.35*Noise.value(wobble,k/1.7,.5,.5),ox,oz);
                        if(isAir(x,floorY+h,z)&&!isAir(x,floorY+h-1,z)) {put(x,floorY+h,z,Block.ICICLE_UP_TIP);icicleCount++;}
                        stalagmiteCount++;
                    }
                    if(under.solid()) hold(x,floorY,z);
                }
            }
            // 7. Hoar frost: feathers of ice grown from the air onto cold rock, near the entrance where the outside air comes in
            // and at the fringe where the pooled cold ends. On roof and walls; the floor is ice or snow.
            long frostCount=0;
            for(int y=1;y<ny-1;y++) for(int z=1;z<nz-1;z++) for(int x=1;x<nx-1;x++) {
                if(codes[(y*nz+z)*nx+x]!=AIR_CODE) continue;
                double s=arcs[z*nx+x];
                if(Double.isNaN(s)||s<1||!cold[z*nx+x]) continue;
                double chill=c.chill(s);
                if(chill<=0) continue;
                boolean face=solid(x,y+1,z);
                for(int[] d:SIDES) if(solid(x+d[0],y,z+d[1])) face=true;
                if(!face) continue;
                double fringe=s-(sill+c.fade*.6);
                double feed=Math.min(1,1.6*Math.exp(-s/(c.ramp*.8))+1.2*Math.exp(-fringe*fringe/(2*Math.pow(c.fade*.25,2))));
                // In growths, not a scatter: frost grows where the air that feeds it moves over the rock, so it coats stretches of
                // roof and wall and leaves the rock between bare. One face in three frosted alone read as confetti.
                double growth=Noise.smooth(Noise.clamp((Noise.value(c.seed^0x46L,(minX+x)/7.0,(minY+y)/5.0,(minZ+z)/7.0)
                        +.35*Noise.value(c.seed^0x47L,(minX+x)/2.7,(minY+y)/2.3,(minZ+z)/2.7)-.6+feed)*3,0,1));
                if(roll(x,y,z,0xF205L)>=chill*growth*.9) continue;
                put(x,y,z,Block.FROST);frostCount++;
                if(solid(x,y+1,z)) hold(x,y+1,z);
                for(int[] d:SIDES) if(solid(x+d[0],y,z+d[1])) hold(x+d[0],y,z+d[1]);
            }
            // Access is an observation of the completed authored volume, not a generation constraint. Frozen falls, fans,
            // icicles and columns may make a real ice cave narrow or impassable; they are retained when their physical support,
            // cold and host checks pass. KEEP/SHELL floors make this a model-envelope diagnostic until native composition
            // proves their collision support.
            var access=diagnoseAccess(c);
            accessRoute=access.route;
            accessRefusal=access.refusal;
            // 8. What was laid.
            long airLeft=0,iceLeft=0,snowLeft=0,iciclesLeft=0,frostLeft=0;long[] byArc=new long[(int)Math.ceil((c.length+1)/10)+1];
            for(int y=0;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                Block b=CODES[codes[(y*nz+z)*nx+x]];
                if(b==Block.AIR) airLeft++;
                else if(b.ice()) iceLeft++;
                else if(b.snow()) snowLeft++;
                else if(b.icicle()) iciclesLeft++;
                else if(b==Block.FROST) frostLeft++;
                if(b.frozen()) {
                    double s=arcs[z*nx+x];
                    if(!Double.isNaN(s)) byArc[Math.clamp((int)Math.floor(Math.max(0,s)/10),0,byArc.length-1)]++;
                }
            }
            // Counted from what is left, not what was tried: a block past the ground or in a warm column is never laid.
            air=airLeft;ice=iceLeft;pond=pondCount;snow=snowLeft;icicles=iciclesLeft;frost=frostLeft;
            stalagmites=stalagmiteCount;columns=columnCount;falls=fallCount;thickest=thick;frozenByArc=byArc;
        }
        private record RouteResult(List<AccessCell> route,String refusal) {}
        private record RouteCell(int x,int y,int z) {}
        private RouteResult diagnoseAccess(Cave c) {
            var starts=new ArrayList<RouteCell>();
            for(int z=0;z<nz;z++) for(int x=0;x<nx;x++) {
                double s=arcs[z*nx+x];
                if(Double.isNaN(s)||s<-OUT||s>OPEN_REACH) continue;
                for(int y=1;y<ny-2;y++) if(walkable(x,y,z)&&openToSky(x,y,z)) starts.add(new RouteCell(x,y,z));
            }
            starts.sort(Comparator.comparingDouble((RouteCell q)->Math.hypot(minX+q.x+.5-c.x,minZ+q.z+.5-c.z))
                    .thenComparingInt(RouteCell::y).thenComparingInt(RouteCell::x).thenComparingInt(RouteCell::z));
            if(starts.isEmpty()) return new RouteResult(List.of(),"NO_BASE_SURFACE_START");
            var queue=new ArrayDeque<RouteCell>();var previous=new HashMap<RouteCell,RouteCell>();
            for(var start:starts) if(previous.putIfAbsent(start,start)==null) queue.add(start);
            RouteCell goal=null;
            while(!queue.isEmpty()&&previous.size()<120_000) {
                var at=queue.removeFirst();double s=arcs[at.z*nx+at.x];
                if(s>=c.ramp+c.hall*.2&&s<=c.ramp+c.hall*.7) {goal=at;break;}
                for(int[] d:SIDES) for(int dy=-1;dy<=1;dy++) {
                    var next=new RouteCell(at.x+d[0],at.y+dy,at.z+d[1]);
                    if(previous.containsKey(next)||!walkable(next.x,next.y,next.z)) continue;
                    var lower=at.y<=next.y?at:next;
                    if(dy!=0&&!isAir(lower.x,lower.y+2,lower.z)) continue;
                    previous.put(next,at);queue.addLast(next);
                }
            }
            if(goal==null) return new RouteResult(List.of(),queue.isEmpty()?"NO_BASE_HALL_ROUTE":"BASE_ROUTE_CAP");
            var reverse=new ArrayList<RouteCell>();
            for(var at=goal;;at=previous.get(at)) {reverse.add(at);if(previous.get(at).equals(at)) break;}
            var route=new ArrayList<AccessCell>(reverse.size());
            for(int i=reverse.size()-1;i>=0;i--) {
                var at=reverse.get(i);route.add(new AccessCell(minX+at.x,minY+at.y,minZ+at.z));
            }
            return new RouteResult(List.copyOf(route),null);
        }
        private boolean walkable(int x,int y,int z) {
            if(x<0||z<0||x>=nx||z>=nz||y<1||y+1>=ny||!isAir(x,y,z)||!isAir(x,y+1,z)) return false;
            Block floor=CODES[get(x,y-1,z)];
            return solid(x,y-1,z)||floor.ice()||floor==Block.SNOW_BLOCK;
        }
        private boolean openToSky(int x,int y,int z) {
            int ground=groundAt(x,z);
            if(ground==Integer.MAX_VALUE) return false;
            for(int q=y;q<=Math.min(ny-1,ground-minY+2);q++) {
                Block code=CODES[get(x,q,z)];int worldY=minY+q;
                if(worldY<=ground) {if(code!=Block.AIR) return false;}
                else if(code==Block.ROCK||code.frozen()) return false;
            }
            return true;
        }
        /** Lays a body of ice round a vertical axis through the column (x, z), offset by (ox, oz), from y0 to y1, its radius per
         *  level k (1 at y0) from the function, which wanders level to level, so a body swells and pinches to one side and another
         *  rather than rising as a prism of one section (a render of one-block pillars read as hewn glass); clear ice in its core, milky packed ice in its skin. A block at the foot is laid
         *  only on something, and one above only on ice laid below or against ice beside it. */
        private void body(int x,int z,int y0,int y1,java.util.function.IntToDoubleFunction radius,double ox,double oz) {
            for(int y=y0;y<=y1;y++) {
                double r=radius.applyAsDouble(y-y0+1);
                for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
                    double d=Math.hypot(dx-ox,dz-oz);
                    if(!(dx==0&&dz==0)&&d>r) continue;
                    if(!isAir(x+dx,y,z+dz)) continue;
                    if(dx!=0||dz!=0) {
                        Block below=CODES[get(x+dx,y-1,z+dz)];
                        boolean held=below.solid()||below.ice()||below.snow();
                        if(!held) {
                            boolean beside=false;
                            for(int[] n:SIDES) if(CODES[get(x+dx+n[0],y,z+dz+n[1])].ice()) beside=true;
                            if(!beside) continue;
                        }
                        if(below.solid()) hold(x+dx,y-1,z+dz);
                    }
                    put(x+dx,y,z+dz,d<.75?Block.ICE:Block.PACKED_ICE);
                }
            }
        }
        /** One frozen fall from a seep at (x, y, z) on a wall toward (wx, wz). Returns whether it laid anything. */
        private boolean fall(int x,int y,int z,int wx,int wz,Cave c) {
            int tx=-wz,tz=wx,cx=x,cz=z,steps=0,laid=0;
            int widest=2+(int)Math.floor(roll(x,y,z,0xFA12L)*4);Block sheet=roll(x,y,z,0xFA13L)<.6?Block.ICE:Block.PACKED_ICE;
            for(int yy=y;yy>0&&steps<48;yy--,steps++) {
                // Hug the wall: step out where it bulges in, step in where it falls back.
                if(solid(cx,yy,cz)) {cx-=wx;cz-=wz;if(solid(cx,yy,cz)) break;}
                else if(!solid(cx+wx,yy,cz+wz)) {
                    if(isAir(cx+wx,yy,cz+wz)) {cx+=wx;cz+=wz;}
                    if(!solid(cx+wx,yy,cz+wz)) break;
                }
                Block here=CODES[get(cx,yy,cz)];
                if(here!=Block.AIR&&!here.frozen()) break;
                boolean landed=!isAir(cx,yy-1,cz)&&!CODES[get(cx,yy-1,cz)].hangs();
                int width=Math.min(widest,1+steps/3);
                for(int k=-(width-1)/2;k<=width/2;k++) {
                    int ax=cx+tx*k,az=cz+tz*k;
                    if(isAir(ax,yy,az)&&solid(ax+wx,yy,az+wz)) {put(ax,yy,az,sheet);hold(ax+wx,yy,az+wz);laid++;}
                }
                // Thicker toward its foot, where more water has frozen onto what froze above it.
                int out=steps>16?2:steps>8?1:0;
                for(int o=1;o<=out;o++) if(isAir(cx-wx*o,yy,cz-wz*o)&&!isAir(cx-wx*(o-1),yy,cz-wz*(o-1))) {put(cx-wx*o,yy,cz-wz*o,Block.PACKED_ICE);laid++;}
                if(landed) {
                    // The fan over the floor where it lands.
                    int radius=Math.min(3,1+steps/8);
                    for(int dz=-radius;dz<=radius;dz++) for(int dx=-radius;dx<=radius;dx++) {
                        if(dx*dx+dz*dz>radius*radius+1) continue;
                        int ax=cx+dx-wx,az=cz+dz-wz;
                        for(int fy=yy+1;fy>=yy-2;fy--) {
                            if(!isAir(ax,fy,az)) continue;
                            Block below=CODES[get(ax,fy-1,az)];
                            if(!(below.solid()||below.ice()||below.snow())) continue;
                            put(ax,fy,az,dx*dx+dz*dz<=1&&steps>10&&isAir(ax,fy+1,az)?Block.PACKED_ICE:Block.ICE);
                            if(below.solid()) hold(ax,fy-1,az);
                            laid++;
                            break;
                        }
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

    public static IceCaves of(PlanetModel model) {return model.iceCaves();}

    IceCaves(PlanetModel model) {
        this.model=model;var grid=model.grid;var config=model.config;int sea=config.seaLevel();double cw=config.cellWidth(),cellArea=cw*cw/1e6;
        // 1. Cold carbonate land cells, weighted by how cold they are.
        float[] weight=new float[grid.count];int carbonate=0,cold=0;
        for(int i=0;i<grid.count;i++) {
            if(model.height(i)<=sea+ABOVE_SEA||carbonateShare(model,i)<CARBONATE) continue;
            carbonate++;
            double t=model.temperature(i);
            if(t>Freezing.MOVING_WATER+SEARCH_MARGIN) continue;
            cold++;
            weight[i]=(float)(.04+Math.pow(Noise.clamp((Freezing.MOVING_WATER+SEARCH_MARGIN-t)/.35,0,1),2));
        }
        // 2. Districts: connected runs of them.
        int[] district=new int[grid.count];Arrays.fill(district,-1);
        var members=new ArrayList<int[]>();int[] queue=new int[grid.count];
        for(int i=0;i<grid.count;i++) {
            if(weight[i]<=0||district[i]>=0) continue;
            int id=members.size(),head=0,tail=0;queue[tail++]=i;district[i]=id;
            while(head<tail) {
                int at=queue[head++];
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(at,dx,dz);
                    if(to!=at&&weight[to]>0&&district[to]<0) {district[to]=id;queue[tail++]=to;}
                }
            }
            int[] cells=Arrays.copyOf(queue,tail);Arrays.sort(cells);members.add(cells);
        }
        record Candidate(int district,long seed) {}
        var candidates=new ArrayList<Candidate>();int held=0;
        for(int d=0;d<members.size();d++) {
            int[] cells=members.get(d);
            double area=cells.length*cellArea;
            long districtSeed=Noise.mix(model.seed^SALT^cells[0]*0x9E3779B97F4A7C15L);
            double expected=DENSITY*area;
            int count=(int)Math.floor(expected)+(Noise.unit(districtSeed^1)<expected-Math.floor(expected)?1:0);
            if(count==0&&area>=MIN_DISTRICT) count=1;
            count=Math.min(count,1+cells.length/4);
            if(count>0) held++;
            for(int n=0;n<count;n++) candidates.add(new Candidate(d,Noise.mix(districtSeed^(n+1)*0xC2B2AE3D27D4EB4FL)));
        }
        candidates.sort(Comparator.comparingLong(Candidate::seed));
        var placed=new ArrayList<Cave>();
        int[] points=new int[5];// 0 wet or low, 1 warm, 2 not a hillside, 3 not carbonate, 4 off the face
        int[] refused=new int[9];// 0 face edge, 1 water over it, 2 warm inside, 3 leaves carbonate, 4 no roof, 5 cave river, 6 crystal chamber, 7 crowding, 8 too deep
        CrystalCaves crystal=null;
        for(int next=0;next<candidates.size();next++) {
            var candidate=candidates.get(next);
            // The columns the first two attempts of the next batch of candidates read, across the pool: the walk below is
            // serial, since each cave is refused beside those before it, but the ground it reads is not. Changes nothing.
            if(next%PlanetModel.BATCH==0) {
                var ahead=new java.util.ArrayList<Long>();
                for(var c:candidates.subList(next,Math.min(candidates.size(),next+PlanetModel.BATCH))) {
                    int[] within=members.get(c.district());
                    double sum=0;double[] running=new double[within.length];
                    for(int k=0;k<within.length;k++) {sum+=weight[within[k]];running[k]=sum;}
                    for(int attempt=0;attempt<Math.min(2,TRIES);attempt++) {
                        long draw=Noise.mix(c.seed()^(long)(attempt+1)*0x632BE59BD9B4E019L);
                        double pick=Noise.unit(draw)*sum;
                        int k=0;while(k<within.length-1&&running[k]<pick) k++;
                        int cell=within[k],face=grid.face(cell);
                        for(int p=0;p<POINTS;p++) {
                            long pd=Noise.mix(draw^(long)(p+1)*0x9E3779B97F4A7C15L);
                            double[] at=grid.block(face,grid.x(cell)+Noise.unit(pd^2)-.5,grid.z(cell)+Noise.unit(pd^3)-.5);
                            ahead.add(PlanetModel.packColumn((int)Math.floor(at[0]),(int)Math.floor(at[1])));
                        }
                    }
                }
                model.prefetch(ahead.stream().mapToLong(Long::longValue).distinct().toArray());
            }
            int[] cells=members.get(candidate.district());
            double total=0;double[] cumulative=new double[cells.length];
            for(int k=0;k<cells.length;k++) {total+=weight[cells[k]];cumulative[k]=total;}
            Cave found=null;
            for(int attempt=0;attempt<TRIES&&found==null;attempt++) {
                long draw=Noise.mix(candidate.seed()^(long)(attempt+1)*0x632BE59BD9B4E019L);
                double pick=Noise.unit(draw)*total;
                int k=0;while(k<cells.length-1&&cumulative[k]<pick) k++;
                int cell=cells[k],face=grid.face(cell);
                for(int p=0;p<POINTS&&found==null;p++) {
                    long pd=Noise.mix(draw^(long)(p+1)*0x9E3779B97F4A7C15L);
                    double[] at=grid.block(face,grid.x(cell)+Noise.unit(pd^2)-.5,grid.z(cell)+Noise.unit(pd^3)-.5);
                    double bx=Math.floor(at[0])+.5,bz=Math.floor(at[1])+.5;
                    if(grid.facePoint(bx,bz).face()!=face) {points[4]++;continue;}
                    var s=model.column((int)Math.floor(bx),(int)Math.floor(bz));
                    if(Double.isFinite(s.water())||s.channelDistance()<4||s.wetland()>=Wetlands.BIOME_BAR||s.height()<sea+ABOVE_SEA) {points[0]++;continue;}
                    if(!Freezing.freezesMovingWater(s.temperature())) {points[1]++;continue;}
                    int ix=(int)Math.floor(bx),iz=(int)Math.floor(bz);
                    double gx=model.column(ix+3,iz).height()-model.column(ix-3,iz).height(),gz=model.column(ix,iz+3).height()-model.column(ix,iz-3).height();
                    double slope=Math.hypot(gx,gz)/6;
                    if(slope<SLOPE_MIN||slope>SLOPE_MAX) {points[2]++;continue;}
                    if(!StoneForests.carbonate(model.lithology.profile(bx,bz).at(Math.floor(s.height())-3))) {points[3]++;continue;}
                    if(crystal==null) crystal=CrystalCaves.of(model);
                    // A few caves of their own sizes and bearings at one portal: a hill too low over one hall holds a smaller one.
                    for(int form=0;form<FORMS&&found==null;form++) {
                        long fd=Noise.mix(pd^SALT^(long)form*0xD1B54A32D192ED03L);
                        double heading=Math.atan2(gz,gx)+(Noise.unit(fd^4)-.5)*.8;
                        var cave=new Cave(model,placed.size(),face,bx,bz,heading,s.height(),s.temperature(),s.moisture(),fd,1-.18*form,Double.POSITIVE_INFINITY);
                        // A hall as tall as the hill over it allows, and never lower than a hall.
                        double deficit=hallDeficit(cave);
                        if(deficit>0) {
                            double cap=cave.hallHeight-deficit*1.15-.5;
                            if(cap<HALL_MIN) {refused[4]++;continue;}
                            cave=new Cave(model,placed.size(),face,bx,bz,heading,s.height(),s.temperature(),s.moisture(),fd,1-.18*form,cap);
                        }
                        int reason=validate(cave,placed,crystal);
                        if(reason>=0) {refused[reason]++;continue;}
                        found=cave;
                    }
                }
            }
            if(found!=null) placed.add(found);
        }
        caves=List.copyOf(placed);districts=held;
        var building=new HashMap<Long,List<Integer>>();
        for(var c:caves)
            for(int bz=Math.floorDiv(c.minZ,BIN);bz<=Math.floorDiv(c.maxZ,BIN);bz++)
                for(int bx=Math.floorDiv(c.minX,BIN);bx<=Math.floorDiv(c.maxX,BIN);bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(c.id);
        bins=new HashMap<>();
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
        census=String.format(Locale.ROOT,"%d ice caves in %d districts (%d carbonate land cells, %d of them cold enough to search, %d districts, %d candidates); "
                        +"portal points refused: %d wet or low, %d warmer than the freezing line, %d not a hillside, %d not on carbonate, %d off the face; "
                        +"caves refused: %d at a face edge, %d under water, %d warm inside, %d leaving carbonate, %d without a roof, %d on a cave river, "
                        +"%d on a crystal chamber, %d crowding another, %d too deep",
                caves.size(),districts,carbonate,cold,members.size(),candidates.size(),points[0],points[1],points[2],points[3],points[4],
                refused[0],refused[1],refused[2],refused[3],refused[4],refused[5],refused[6],refused[7],refused[8]);
    }

    /** The share of a cell's stratigraphic column that is limestone or karst. */
    public static double carbonateShare(PlanetModel model,int cell) {
        var sequence=model.lithology.sequence(cell);int carbonate=0;
        for(var unit:sequence) if(StoneForests.carbonate(unit)) carbonate++;
        return carbonate/(double)sequence.length;
    }

    /** How far the hall's roof rises into the rock it must leave over itself, at worst, in blocks (0 or less where it fits). */
    private double hallDeficit(Cave c) {
        double worst=0;
        for(double s=c.ramp;s<=c.sill();s+=3) {
            double[] at=c.spine(s),t=c.tangent(s);
            double width=c.widthAt(s)+1,ceiling=c.ceilingAt(s)+c.heightAt(s)*c.heightAmp+1.3;
            for(int off=-1;off<=1;off++) {
                var col=model.column((int)Math.floor(at[0]-t[1]*off*width),(int)Math.floor(at[1]+t[0]*off*width));
                worst=Math.max(worst,ceiling+ROOF-col.height());
            }
        }
        return worst;
    }
    /** Why a cave cannot stand where it was sited (an index into the census's refusals), or -1 where it can. */
    private int validate(Cave c,List<Cave> placed,CrystalCaves crystal) {
        var grid=model.grid;
        var p=grid.facePoint(c.x,c.z);
        double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
        double margin=(c.length+c.reach()+OUT)/model.config.cellWidth()+2;
        if(gx-margin<0||gz-margin<0||gx+margin>grid.n-1||gz+margin>grid.n-1) return 0;
        for(var o:placed) {
            if(o.face!=c.face) continue;
            if(Math.hypot(o.x-c.x,o.z-c.z)<SPACING) return 7;
            if(o.maxX>=c.minX&&o.minX<=c.maxX&&o.maxZ>=c.minZ&&o.minZ<=c.maxZ) return 7;
        }
        for(double s=-OUT*.5;s<=c.length;s+=3) {
            double[] at=c.spine(s),t=c.tangent(s);
            double width=c.widthAt(s)+1,floor=c.floorAt(s),ceiling=c.ceilingAt(s)+c.heightAt(s)*c.heightAmp+1.3;
            if(floor-4<MIN_FLOOR_Y) return 8;
            for(int off=-1;off<=1;off++) {
                double qx=at[0]-t[1]*off*width,qz=at[1]+t[0]*off*width;
                if(grid.facePoint(qx,qz).face()!=c.face) return 0;
                var col=model.column((int)Math.floor(qx),(int)Math.floor(qz));
                if(Double.isFinite(col.water())||col.wetland()>=Wetlands.BIOME_BAR||col.channelDistance()<2.5) return 1;
                if(s>=OPEN_REACH&&col.height()-ceiling<ROOF) return 4;
                if(s>=0&&s<=c.sill()+c.fade&&!Freezing.freezesMovingWater(col.temperature())) return 2;
            }
            if(s>=0&&((int)s)%9<3&&carbonateShare(model,grid.cellAt(at[0],at[1]))<CARBONATE) return 3;
        }
        for(var chamber:crystal.chambers())
            if(chamber.maxX>=c.minX&&chamber.minX<=c.maxX&&chamber.maxZ>=c.minZ&&chamber.minZ<=c.maxZ&&chamber.maxY>=c.minY&&chamber.minY<=c.maxY) return 6;
        var rivers=model.caveRivers();
        for(double s=0;s<=c.length;s+=4) {
            double[] at=c.spine(s),t=c.tangent(s);double width=c.widthAt(s)+SHELL+2;
            for(int off=-1;off<=1;off++) {
                var river=rivers.column((int)Math.floor(at[0]-t[1]*off*width),(int)Math.floor(at[1]+t[0]*off*width));
                if(river!=null&&river.carves()) return 5;
            }
        }
        if(!wholeFootprintHasRoof(c)) return 4;
        return -1;
    }
    /** The sparse spine reads above reject most bad forms cheaply; this final pass uses the volume's exact integer columns and
     * block centres. A hollow can otherwise reach a dip between sampled cross-section points or between the three-block steps. */
    private boolean wholeFootprintHasRoof(Cave c) {
        double reach=c.reach()+1;
        for(int bz=c.minZ;bz<=c.maxZ;bz++) for(int bx=c.minX;bx<=c.maxX;bx++) {
            double[] frame=c.frame(bx+.5,bz+.5);
            if(frame[2]>0||Math.abs(frame[1])>reach||(float)frame[0]<OPEN_REACH) continue;
            double floor=c.floorAt(frame[0]),ceiling=c.ceilingAt(frame[0])+3;
            int highest=Integer.MIN_VALUE;
            for(int y=Math.min(c.maxY,(int)Math.ceil(ceiling));y>=Math.max(c.minY,(int)Math.floor(floor-4));y--)
                if(c.open(bx,y,bz,frame)) {highest=y;break;}
            if(highest!=Integer.MIN_VALUE&&model.column(bx,bz).top(model.config.seaLevel())-highest<ROOF) return false;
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
    /** The biome claim at a block (a quart's centre): inside a cave, its air and what is laid in it, where the cold reaches
     *  (the trap and its fringe, in columns whose winter freezes moving water; the cave beyond is ordinary rock and keeps the depth
     *  parameter's biome). The caller bounds it
     *  under its column's ground by {@link #CLAIM_DEPTH}, so it never names a quart at the surface or in the open cut. */
    public boolean claims(int bx,int y,int bz) {
        if(caves.isEmpty()) return false;
        int[] ids=bins.get(key(Math.floorDiv(bx,BIN),Math.floorDiv(bz,BIN)));
        if(ids==null) return false;
        for(int id:ids) {
            var c=caves.get(id);
            if(!c.contains(bx,y,bz)) continue;
            var v=c.volume();
            if(!v.code(bx,y,bz).interior()) continue;
            if(v.cold(bx,bz)) return true;
        }
        return false;
    }
}
