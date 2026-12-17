package org.realisticworldgen.planet;

import java.util.*;

/**
 * Rare mercury-bearing fault galleries under the planet's existing cinnabar provinces.
 *
 * <p>The coarse model chooses sites; local mapped faults, conjugate joints, beds, host permeability and heat then build
 * a connected, asymmetric fracture graph. Overlapping swept fissures create the only larger junctions. Mercury occupies
 * a low graph junction with its solid floor and rim encoded in the same volume, never a standalone spherical chamber.</p>
 */
public final class MercuryCaves {
    public static final int ROOF_MIN=28,SHELL=2,MIN_FLOOR_Y=-42;
    static final double HEAT_BAR=.55,DISTRICT_BAR=.42,HEART_SPACING=256,HEART_Q=.6;
    static final int MAX_ATTEMPTS=12;
    /** Thickness, in blocks, of the sinter ring that closes a pool (3.4.4). */
    static final double RING_BLOCKS=1.5;
    private static final long ISLAND_SALT=0x1517_A11DL,BED_SALT=0xBED5_A17L,KNOB_SALT=0x4B0B_5A17L;
    private static final long SALT=0x4d45_5243_5552_59L;
    private static final int BIN=64;

    public enum Block {
        KEEP,AIR,SHELL,CINNABAR,REDSTONE,MERCURY,VERMILION,QUICKSILVER_ORE,SINTER,BLEACHED;
        public boolean interior(){return this==AIR||this==MERCURY;}
        public boolean solid(){return this==SHELL||this==CINNABAR||this==REDSTONE||this==VERMILION
                ||this==QUICKSILVER_ORE||this==SINTER||this==BLEACHED;}
    }

    /** One swept fracture. Endpoint apertures come from local joints, host permeability and hydrothermal strength. */
    public record Fracture(int id,double x0,double z0,double x1,double z1,double floor0,double floor1,
                           double width0,double width1,double height0,double height1,Lithology.Unit host,
                           double jointStrength,double veinPhase) {
        public Fracture {
            if(id<0||Math.hypot(x1-x0,z1-z0)<3||width0<.7||width1<.7||height0<1||height1<1||host==null)
                throw new IllegalArgumentException("invalid mercury fracture");
        }
        public double length(){return Math.hypot(x1-x0,z1-z0);}
    }
    /** An irregular sink at an actual graph junction. Every basin is wholly owned by its anchor chunk. */
    public record Basin(int id,int x,int z,int surfaceY,double radiusX,double radiusZ,double phase) {
        public Basin {if(id<0||radiusX<1.5||radiusZ<1.5||radiusX>4.25||radiusZ>4.25)throw new IllegalArgumentException("invalid mercury basin");}
        public int ownerChunkX(){return Math.floorDiv(x,16);}public int ownerChunkZ(){return Math.floorDiv(z,16);}
        boolean contains(int bx,int bz) {
            return edgeDistance(bx,bz)<=0;
        }
        double edgeDistance(int bx,int bz){double dx=(bx+.5-x)/radiusX,dz=(bz+.5-z)/radiusZ,a=Math.atan2(dz,dx);
            return Math.hypot(dx,dz)-(1+.13*Math.sin(3*a+phase)+.07*Math.sin(5*a-phase*.7));}
        /** Half-size of the square bitmap round the basin that holds its pool, ring, lip, islands and knobs. */
        public int reach(){return (int)Math.ceil(Math.max(radiusX,radiusZ)*(1.2+RING_BLOCKS/Math.min(radiusX,radiusZ)))+1;}
        int floorAt(int bx,int bz) {
            double dx=(bx+.5-x)/radiusX,dz=(bz+.5-z)/radiusZ,d=Math.clamp(Math.hypot(dx,dz),0,1);
            return surfaceY-2+(int)Math.floor(2*d*d);
        }
    }
    private record Node(double x,double z,double floor,double width,double height,Structure.Sample structure,Lithology.Unit host) {}
    private record Network(List<Fracture> fractures,List<Basin> basins) {}
    private record Cross(Fracture fracture,double t,double along,double lateral,double width,double floor,double roof) {}

    /** A connected, fault-guided fracture network. No ellipsoid or standalone chamber participates in its geometry. */
    public static final class Chamber {
        public final int id,cell,x,z,floor,halfX,halfZ,height,poolRadius,poolSurface;
        public final double heading,heat,district;public final long seed;
        public final int minX,maxX,minY,maxY,minZ,maxZ;
        private final List<Fracture> fractures;private final List<Basin> basins;private final Footprint[] footprints;

        public Chamber(int id,int cell,int x,int z,int floor,int halfX,int halfZ,int height,int poolRadius,
                       double heading,double heat,double district,long seed) {
            this(id,cell,x,z,floor,halfX,halfZ,height,poolRadius,heading,heat,district,seed,
                    fixtureNetwork(x,z,floor,halfX,halfZ,height,poolRadius,heading,seed));
        }
        Chamber(int id,int cell,int x,int z,int floor,int halfX,int halfZ,int height,int poolRadius,
                double heading,double heat,double district,long seed,PlanetModel model) {
            this(id,cell,x,z,floor,halfX,halfZ,height,poolRadius,heading,heat,district,seed,
                    generatedNetwork(model,x,z,floor,halfX,halfZ,height,poolRadius,heading,heat,district,seed));
        }
        private Chamber(int id,int cell,int x,int z,int floor,int halfX,int halfZ,int height,int poolRadius,
                        double heading,double heat,double district,long seed,Network network) {
            if(id<0||cell<0||halfX<7||halfZ<5||height<7||poolRadius<2||poolRadius>5||network.fractures.isEmpty()||network.basins.isEmpty())
                throw new IllegalArgumentException("invalid mercury network");
            this.id=id;this.cell=cell;this.x=x;this.z=z;this.floor=floor;this.halfX=halfX;this.halfZ=halfZ;this.height=height;
            this.poolRadius=poolRadius;this.poolSurface=floor;this.heading=heading;this.heat=heat;this.district=district;this.seed=seed;
            fractures=List.copyOf(network.fractures);basins=List.copyOf(network.basins);
            double lx=Double.POSITIVE_INFINITY,hx=Double.NEGATIVE_INFINITY,lz=lx,hz=Double.NEGATIVE_INFINITY,ly=lx,hy=Double.NEGATIVE_INFINITY;
            for(var f:fractures){double w=Math.max(f.width0,f.width1)+SHELL+1;lx=Math.min(lx,Math.min(f.x0,f.x1)-w);hx=Math.max(hx,Math.max(f.x0,f.x1)+w);
                lz=Math.min(lz,Math.min(f.z0,f.z1)-w);hz=Math.max(hz,Math.max(f.z0,f.z1)+w);ly=Math.min(ly,Math.min(f.floor0,f.floor1)-SHELL-3);hy=Math.max(hy,Math.max(f.floor0+f.height0,f.floor1+f.height1)+SHELL);}
                        // The box also covers every basin's footprint square, its pool-bed band and its dome with the two-block roof above it (3.4.5).
            for(var b:basins){int r=b.reach();lx=Math.min(lx,b.x-r);hx=Math.max(hx,b.x+r);lz=Math.min(lz,b.z-r);hz=Math.max(hz,b.z+r);
                ly=Math.min(ly,b.surfaceY-2-SHELL);hy=Math.max(hy,b.surfaceY+STAIR_HEADROOM+SHELL+1);}
            minX=(int)Math.floor(lx);maxX=(int)Math.ceil(hx);minZ=(int)Math.floor(lz);maxZ=(int)Math.ceil(hz);minY=(int)Math.floor(ly);maxY=(int)Math.ceil(hy);
            footprints=new Footprint[basins.size()];
            for(int i=0;i<footprints.length;i++)footprints[i]=new Footprint(fractures,seed,basins.get(i));
        }
        /** Test-only: the fixture network, with the Quicksilver Stair built over it when {@code stair} (the public constructor never builds one). */
        public static Chamber fixture(int id,int cell,int x,int z,int floor,int halfX,int halfZ,int height,int poolRadius,
                               double heading,double heat,double district,long seed,boolean stair) {
            var network=fixtureNetwork(x,z,floor,halfX,halfZ,height,poolRadius,heading,seed);
            if(stair)network=new Network(network.fractures,
                    stairBasins(network.fractures,network.basins.get(0),seed,3,false,false,new StairLog(x,z)));
            return new Chamber(id,cell,x,z,floor,halfX,halfZ,height,poolRadius,heading,heat,district,seed,network);
        }
        public List<Fracture> fractures(){return fractures;}public List<Basin> basins(){return basins;}
        /** The block {@code /planet locate} sends a player to: the feet cell, with the fracture it lies on. */
        public record LocateCell(int x,int y,int z,double fractureLength) {
            /** True for the feet cell and the head cell above it: the cells the region dress must keep clear (MC-13). */
            public boolean covers(int bx,int by,int bz){return bx==x&&bz==z&&(by==y||by==y+1);}
        }
        /**
         * A block of the gallery's own air, over a solid floor (never over the pools), at the middle of the longest fracture
         * that has one, with the cell above it also air; null when no fracture has such a cell. Moved from {@code PlanetSites.mercurySite}.
         */
        public LocateCell locateCell() {
            var sorted=new java.util.ArrayList<>(fractures);
            sorted.sort(java.util.Comparator.comparingDouble(Fracture::length).reversed());
            for(var f:sorted) for(double t:new double[]{.5,.4,.6,.3,.7,.2,.8}) {
                int x=(int)Math.floor(f.x0()+(f.x1()-f.x0())*t),z=(int)Math.floor(f.z0()+(f.z1()-f.z0())*t);
                int y=(int)Math.floor(f.floor0()+(f.floor1()-f.floor0())*t)+1;
                if(code(x,y,z)==Block.AIR&&code(x,y+1,z)==Block.AIR&&code(x,y-1,z).solid())return new LocateCell(x,y,z,f.length());
            }
            return null;
        }
        public boolean contains(int bx,int y,int bz){return bx>=minX&&bx<=maxX&&y>=minY&&y<=maxY&&bz>=minZ&&bz<=maxZ;}
        public boolean coversColumn(int bx,int bz) {
            for(var f:fractures){var c=cross(f,bx,bz);if(c.lateral<=c.width+SHELL)return true;}
            for(var fp:footprints)if(fp.is(fp.footprint,bx,bz))return true;
            return false;
        }
        public int basinFloor(int bx,int bz){for(var basin:basins)if(basin.contains(bx,bz))return basin.floorAt(bx,bz);return (int)Math.floor(nearest(bx,bz).floor);}
        public int poolId(int bx,int y,int bz){if(code(bx,y,bz)!=Block.MERCURY)return -1;int i=basinAt(bx,bz);return i<0?-1:basins.get(i).id;}
        /** The index of the basin whose pool holds this column (a bitmap lookup), or -1. */
        public int basinAt(int bx,int bz){for(int i=0;i<footprints.length;i++)if(footprints[i].is(footprints[i].pool,bx,bz))return i;return -1;}
        /** True where footprint {@code i} (pool, ring, lip, in plan) holds this column. */
        boolean footprintAt(int i,int bx,int bz){return footprints[i].is(footprints[i].footprint,bx,bz);}
        /**
         * True where a basin's footprint is: pool, ring, lip, islands and knobs from the floor band up, the dome and its
         * two-block roof above the lip crest, and the dam foot down to the fissure floor (so the region pass never rezones them).
         */
        public boolean footprintOwns(int bx,int y,int bz){
            for(int i=0;i<footprints.length;i++)if(footprints[i].is(footprints[i].footprint,bx,bz)){
                var b=basins.get(i);if(y>b.surfaceY+STAIR_HEADROOM+SHELL)return false;
                int low=b.floorAt(bx,bz)-SHELL;
                if(footprints[i].is(footprints[i].inside,bx,bz)){int foot=fissureFloor(bx,bz);if(foot!=Integer.MAX_VALUE)low=Math.min(low,foot+1);}
                return y>=low;}
            return false;
        }
        /** The lowest fissure floor under this column (the foot of a dam stands on it), or MAX_VALUE where no fracture covers it. */
        private int fissureFloor(int bx,int bz){
            int low=Integer.MAX_VALUE;
            for(var f:fractures){var c=cross(f,bx,bz);if(c.lateral<=c.width)low=Math.min(low,(int)Math.floor(c.floor));}
            return low;
        }
        private boolean fissureAir(int bx,int y,int bz){
            for(var f:fractures){var c=cross(f,bx,bz);if(c.lateral<=c.width&&y>Math.floor(c.floor)&&y<=Math.floor(c.roof))return true;}
            return false;
        }

        public Block code(int bx,int y,int bz) {
            if(!contains(bx,y,bz))return Block.KEEP;
            for(int i=0;i<footprints.length;i++) {
                var fp=footprints[i];int cell=fp.index(bx,bz);if(cell<0||!fp.footprint[cell])continue;
                var basin=basins.get(i);int floor=basin.floorAt(bx,bz);
                boolean pool=fp.pool[cell],lip=fp.lip[cell],inside=fp.inside[cell];
                if(pool&&fp.islandSite(cell)&&(cell==fp.forcedIsland||hash(ISLAND_SALT,basin,bx,bz)<.10)&&y>floor&&y<=basin.surfaceY+1)return Block.QUICKSILVER_ORE;
                if(pool&&y>floor&&y<=basin.surfaceY)return Block.MERCURY;
                if(pool&&y==floor&&hash(BED_SALT,basin,bx,bz)<.45)return Block.QUICKSILVER_ORE;
                if(y>=floor-SHELL&&y<=floor)return Block.SHELL;
                if(lip&&y==basin.surfaceY+1&&(cell==fp.forcedKnob||hash(KNOB_SALT,basin,bx,bz)<.25))return Block.QUICKSILVER_ORE;
                if(lip&&y>floor&&y<=basin.surfaceY+1)return Block.SINTER;
                if(!pool&&!lip&&y>floor&&y<=basin.surfaceY+1)return Block.SHELL;
                // The stair rows (3.4.5): a dome of dry air over the dam crest, the dam's foot standing on the fissure floor,
                // and the two-block roof above the dome (never capping a taller fissure).
                if(inside&&y>(pool?basin.surfaceY:basin.surfaceY+1)&&y<=basin.surfaceY+STAIR_HEADROOM)return Block.AIR;
                if(inside&&y<floor-SHELL){int low=fissureFloor(bx,bz);if(low!=Integer.MAX_VALUE&&y>low)return Block.SINTER;}
                if(y>basin.surfaceY+STAIR_HEADROOM&&y<=basin.surfaceY+STAIR_HEADROOM+SHELL&&!fissureAir(bx,y,bz))
                    return mineral(nearest(bx,bz),1,bx,y,bz);
                break;
            }
            if(fissureAir(bx,y,bz))return Block.AIR;
            Cross mineral=null;int intersections=0;
            for(var f:fractures){var c=cross(f,bx,bz);if(c.lateral<=c.width+SHELL&&y>=Math.floor(c.floor)-SHELL&&y<=Math.ceil(c.roof)+SHELL){intersections++;if(mineral==null||c.lateral-c.width<mineral.lateral-mineral.width)mineral=c;}}
            return mineral==null?Block.KEEP:mineral(mineral,intersections,bx,y,bz);
        }
        private double hash(long salt,Basin basin,int bx,int bz){return hash(seed,salt,basin,bx,bz);}
        static double hash(long seed,long salt,Basin basin,int bx,int bz) {
            return Noise.unit(Noise.mix(seed^salt^basin.id*0x9E3779B97F4A7C15L^(long)bx*0xC2B2AE3D27D4EB4FL^(long)bz*0x165667B19E3779F9L));
        }
        /** The bitmaps of one basin (3.4.4): pool, the neighbourhood ring that closes it, the lip, and the forced knob and island. */
        private static final class Footprint {
            final int x0,z0,n;final boolean[] pool,footprint,lip,inside;int forcedKnob=-1,forcedIsland=-1;
            private final double[] edge;private final double minRadius;
            Footprint(List<Fracture> fractures,long seed,Basin b) {
                int reach=b.reach();x0=b.x-reach;z0=b.z-reach;n=2*reach+1;minRadius=Math.min(b.radiusX,b.radiusZ);
                pool=new boolean[n*n];footprint=new boolean[n*n];lip=new boolean[n*n];edge=new double[n*n];
                inside=new boolean[n*n];
                for(int zi=0;zi<n;zi++)for(int xi=0;xi<n;xi++){int i=zi*n+xi;
                    edge[i]=b.edgeDistance(x0+xi,z0+zi);inside[i]=insidePlan(fractures,x0+xi,z0+zi);pool[i]=edge[i]<=0&&inside[i];}
                for(int zi=0;zi<n;zi++)for(int xi=0;xi<n;xi++){int i=zi*n+xi;
                    if(pool[i]){footprint[i]=true;continue;}
                    boolean near=false;
                    for(int dz=-1;dz<=1&&!near;dz++)for(int dx=-1;dx<=1;dx++){int nx=xi+dx,nz=zi+dz;
                        if(nx>=0&&nz>=0&&nx<n&&nz<n&&pool[nz*n+nx]){near=true;break;}}
                    boolean ring=near||(edge[i]*minRadius<=RING_BLOCKS&&inside[i]);
                    footprint[i]=ring;lip[i]=ring&&inside[i];
                }
                double bestKnob=2,bestIsland=2;
                for(int zi=0;zi<n;zi++)for(int xi=0;xi<n;xi++){int i=zi*n+xi;
                    if(lip[i]){double h=hash(seed,KNOB_SALT,b,x0+xi,z0+zi);if(h<bestKnob){bestKnob=h;forcedKnob=i;}}
                    if(minRadius>=2.5&&pool[i]&&edge[i]<=-.30){double h=hash(seed,ISLAND_SALT,b,x0+xi,z0+zi);if(h<bestIsland){bestIsland=h;forcedIsland=i;}}
                }
            }
            /** True when every footprint cell lies in the chunk that holds (bx,bz): the basin's owner chunk. */
            boolean insideChunk(int bx,int bz) {
                int cx=Math.floorDiv(bx,16)*16,cz=Math.floorDiv(bz,16)*16;
                for(int zi=0;zi<n;zi++)for(int xi=0;xi<n;xi++)if(footprint[zi*n+xi]){int wx=x0+xi,wz=z0+zi;if(wx<cx||wx>cx+15||wz<cz||wz>cz+15)return false;}
                return true;
            }
            /** True when the two footprints share a cell. */
            boolean shares(Footprint other) {
                for(int zi=0;zi<n;zi++)for(int xi=0;xi<n;xi++)if(footprint[zi*n+xi]&&other.is(other.footprint,x0+xi,z0+zi))return true;
                return false;
            }
            boolean islandSite(int cell){return minRadius>=2.5&&edge[cell]<=-.30;}
            int index(int bx,int bz){int xi=bx-x0,zi=bz-z0;return xi<0||zi<0||xi>=n||zi>=n?-1:zi*n+xi;}
            boolean is(boolean[] map,int bx,int bz){int i=index(bx,bz);return i>=0&&map[i];}
        }
        /** Static over a fracture list (it reads only the fractures), so the stair builder can use it before the chamber exists. */
        static boolean insidePlan(List<Fracture> fractures,int bx,int bz){for(var f:fractures){var c=cross(f,bx,bz);if(c.lateral<=c.width)return true;}return false;}
        private Cross nearest(int bx,int bz){Cross best=null;for(var f:fractures){var c=cross(f,bx,bz);if(best==null||c.lateral<best.lateral)best=c;}return best;}
        static Cross cross(Fracture f,int bx,int bz) {
            double dx=f.x1-f.x0,dz=f.z1-f.z0,len2=dx*dx+dz*dz;
            double raw=((bx+.5-f.x0)*dx+(bz+.5-f.z0)*dz)/len2,t=Math.clamp(raw,0,1),cx=f.x0+dx*t,cz=f.z0+dz*t;
            double signed=((bx+.5-cx)*-dz+(bz+.5-cz)*dx)/Math.sqrt(len2),along=t*Math.sqrt(len2);
            double over=raw<0?-raw*Math.sqrt(len2):raw>1?(raw-1)*Math.sqrt(len2):0;
            double width=f.width0+(f.width1-f.width0)*t;
            double undulation=.42*Math.sin(t*Math.PI*2+f.veinPhase)+.16*Math.sin(t*Math.PI*5-f.veinPhase*.6);
            double base=f.floor0+(f.floor1-f.floor0)*t+undulation+.10*signed;
            double roof=base+f.height0+(f.height1-f.height0)*t;
            return new Cross(f,t,along,Math.hypot(signed,over),width,base,roof);
        }
        private Block mineral(Cross c,int intersections,int bx,int y,int bz) {
            var f=c.fracture;double wall=(bx+.5-f.x0)*(-(f.z1-f.z0))/f.length()+(bz+.5-f.z0)*(f.x1-f.x0)/f.length();
            double low=Math.sin(wall*.47+y*.13+f.veinPhase+.18*Math.sin((bx+bz)*.09));
            double cross=Math.sin(c.along*.31-y*.19+f.veinPhase*1.7);
            if(heat>=HEAT_BAR&&(intersections>1||f.jointStrength>.18||district>.58)
                    &&(intersections>1||Math.abs(wall)<2.2)&&Math.abs(cross)<.30)return Block.REDSTONE;
            if(Math.abs(low)<.72||f.host==Lithology.Unit.CINNABAR)return Block.CINNABAR;
            return Block.SHELL;
        }
        public boolean claims(int bx,int y,int bz){return code(bx,y,bz).interior();}
        public boolean owns(int bx,int y,int bz){return code(bx,y,bz)!=Block.KEEP;}
        public long mercuryBlocks(){long count=0;for(int bz=minZ;bz<=maxZ;bz++)for(int bx=minX;bx<=maxX;bx++)for(int y=minY;y<=maxY;y++)if(code(bx,y,bz)==Block.MERCURY)count++;return count;}

        private Chamber translated(int dy,PlanetModel model) {
            var shifted=new ArrayList<Fracture>(fractures.size());
            for(var f:fractures)shifted.add(new Fracture(f.id,f.x0,f.z0,f.x1,f.z1,f.floor0+dy,f.floor1+dy,
                    f.width0,f.width1,f.height0,f.height1,f.host,f.jointStrength,f.veinPhase));
            var sinks=new ArrayList<Basin>(basins.size());
            for(var b:basins)sinks.add(new Basin(b.id,b.x,b.z,b.surfaceY+dy,b.radiusX,b.radiusZ,b.phase));
            return new Chamber(id,cell,x,z,floor+dy,halfX,halfZ,height,poolRadius,heading,heat,district,seed,
                    new Network(shifted,sinks));
        }
    }

    /** Test hook: the chamber {@code base} with its fractures and basins replaced (synthetic pools of any radius and phase). */
    static Chamber withNetwork(Chamber base,List<Fracture> fractures,List<Basin> basins) {
        return new Chamber(base.id,base.cell,base.x,base.z,base.floor,base.halfX,base.halfZ,base.height,base.poolRadius,
                base.heading,base.heat,base.district,base.seed,new Network(fractures,basins));
    }

    private static Network fixtureNetwork(int x,int z,int floor,int halfX,int halfZ,int height,int pool,
                                          double heading,long seed) {
        double px=Math.cos(heading),pz=Math.sin(heading),sx=-pz,sz=px;
        var centre=fixtureNode(x,z,floor,2.1,Math.max(2,height*.50));
        var back=fixtureNode(x-px*halfX*(.72+.2*Noise.unit(seed^1)),z-pz*halfX*(.72+.2*Noise.unit(seed^1)),floor+1,1.35,Math.max(1.4,height*.28));
        var front=fixtureNode(x+px*halfX*(.82+.22*Noise.unit(seed^2)),z+pz*halfX*(.82+.22*Noise.unit(seed^2)),floor+2,1.65,Math.max(1.6,height*.34));
        var left=fixtureNode(x+sx*halfZ*(.72+.28*Noise.unit(seed^3)),z+sz*halfZ*(.72+.28*Noise.unit(seed^3)),floor+1,1.4,Math.max(1.3,height*.27));
        var right=fixtureNode(x-sx*halfZ*(.50+.30*Noise.unit(seed^4)),z-sz*halfZ*(.50+.30*Noise.unit(seed^4)),floor+3,1.0,1.25);
        var fractures=new ArrayList<Fracture>();add(fractures,back,centre,seed);add(fractures,centre,front,seed);
        add(fractures,centre,left,seed);add(fractures,centre,right,seed);
        if(Noise.unit(seed^5)>.22){var far=fixtureNode(front.x+px*halfX*(.42+.28*Noise.unit(seed^6)),front.z+pz*halfX*(.42+.28*Noise.unit(seed^6)),floor+4,1.05,1.35);add(fractures,front,far,seed);}
        if(Noise.unit(seed^7)>.38){var spur=fixtureNode(left.x-px*halfX*.25+sx*halfZ*.35,left.z-pz*halfX*.25+sz*halfZ*.35,floor+3,1.0,1.15);add(fractures,left,spur,seed);}
        if(Noise.unit(seed^8)>.62){var spur=fixtureNode(right.x+px*halfX*.18-sx*halfZ*.4,right.z+pz*halfX*.18-sz*halfZ*.4,floor+4,.9,1.1);add(fractures,right,spur,seed);}
        var basin=new Basin(0,x,z,floor,Math.min(4.1,pool+.35),Math.min(3.8,pool*.78+.3),Noise.unit(seed^0x51L)*Math.PI*2);
        return new Network(fractures,List.of(basin));
    }

    private static Node fixtureNode(double x,double z,double floor,double width,double height) {
        return new Node(x,z,floor,width,height,null,Lithology.Unit.CINNABAR);
    }

    // ---- The Quicksilver Stair (3.4.5): terraced pools climbing the main fault -----------------------------------------
    /** Terraces per gallery beyond the central pool. MC-11a shipped 0; MC-11b sets 3 with the per-basin ownership work and its tests. */
    static final int STAIR_MAX=3,STAIR_HEADROOM=3;
    static final double STAIR_R_MIN=1.5,STAIR_R_MAX=2.4;
    /** What the generator really uses. The census probe sets these before it builds a planet (it is a separate JVM). */
    static volatile int stairMax=STAIR_MAX;
    /** Prepared switch 1 (3.4.5): a terrace may sit on a floor one block below the previous surface (raised by up to 2). */
    static volatile boolean stairLowerNatural=false;
    /** Prepared switch 2 (3.4.5): the back-fracture chain is walked too when the front chain gave one terrace or none. */
    static volatile boolean stairBothChains=false;
    /** Probe hook: receives one log per generated gallery (also for sites later refused by depth or water). */
    static volatile java.util.function.Consumer<StairLog> stairSink;

    /** What the stair builder saw for one gallery: terraces, the S of the first one and why sites were refused. */
    static final class StairLog {
        final int x,z;int terraces,sites,room,chunk,overlap,step;double firstS=-1,frontLength,backLength;boolean fallbackWalked;
        StairLog(int x,int z){this.x=x;this.z=z;}
    }

    /**
     * The central basin plus up to {@code max} terraces (3.4.5). Walks the centre-front(-far) polyline, then the back
     * fracture as the fallback chain. Every terrace owns its footprint inside one chunk, never overlaps another footprint,
     * and rises by 1 or 2 over the previous surface.
     */
    static List<Basin> stairBasins(List<Fracture> fractures,Basin central,long seed,int max,boolean lowerNatural,boolean bothChains,StairLog log) {
        var basins=new ArrayList<Basin>();basins.add(central);
        if(max<=0||fractures.size()<2)return basins;
        var feet=new ArrayList<Chamber.Footprint>();feet.add(new Chamber.Footprint(fractures,seed,central));
        var front=fractures.get(1);Fracture far=null;
        for(var f:fractures)if(f.id()>1&&Math.hypot(f.x0()-front.x1(),f.z0()-front.z1())<1e-6){far=f;break;}
        double[] chain=far==null?new double[]{front.x0(),front.z0(),front.x1(),front.z1()}
                :new double[]{front.x0(),front.z0(),front.x1(),front.z1(),far.x1(),far.z1()};
        log.frontLength=polylineLength(chain);
        walkStair(chain,basins,feet,fractures,seed,max,lowerNatural,log);
        int terraces=basins.size()-1;
        if(terraces<=(bothChains?1:0)){
            var back=fractures.get(0);log.fallbackWalked=true;
            double[] backChain={back.x1(),back.z1(),back.x0(),back.z0()};log.backLength=polylineLength(backChain);
            walkStair(backChain,basins,feet,fractures,seed,max,lowerNatural,log);
        }
        log.terraces=basins.size()-1;
        return basins;
    }
    private static double polylineLength(double[] p){double len=0;for(int i=2;i<p.length;i+=2)len+=Math.hypot(p[i]-p[i-2],p[i+1]-p[i-1]);return len;}
    private static double[] pointAt(double[] p,double s) {
        for(int i=2;i<p.length;i+=2){double seg=Math.hypot(p[i]-p[i-2],p[i+1]-p[i-1]);
            if(s<=seg||i+2>=p.length){double t=seg<1e-9?0:Math.min(1,s/seg);return new double[]{p[i-2]+(p[i]-p[i-2])*t,p[i-1]+(p[i+1]-p[i-1])*t};}
            s-=seg;}
        return new double[]{p[0],p[1]};
    }
    private static void walkStair(double[] chain,List<Basin> basins,List<Chamber.Footprint> feet,List<Fracture> fractures,long seed,
                                  int max,boolean lowerNatural,StairLog log) {
        double length=polylineLength(chain);Basin prev=basins.get(0);
        for(double s=4.0;s<=length-1.5&&basins.size()<1+max;s+=.5) {
            double[] point=pointAt(chain,s);int bx=(int)Math.floor(point[0]),bz=(int)Math.floor(point[1]);
            log.sites++;String reason="room";boolean accepted=false;
            for(double r:new double[]{STAIR_R_MAX,2.0,STAIR_R_MIN}) {
                var candidate=new Basin(basins.size(),bx,bz,0,r,Math.max(1.5,.9*r),Noise.unit(seed^0x57A1L^basins.size())*Math.PI*2);
                var fp=new Chamber.Footprint(fractures,seed,candidate);
                int pools=0,natural=Integer.MIN_VALUE;
                for(int zi=0;zi<fp.n;zi++)for(int xi=0;xi<fp.n;xi++)if(fp.pool[zi*fp.n+xi]) {
                    pools++;int low=Integer.MAX_VALUE;
                    for(var f:fractures){var c=Chamber.cross(f,fp.x0+xi,fp.z0+zi);if(c.lateral()<=c.width())low=Math.min(low,(int)Math.floor(c.floor()));}
                    if(low!=Integer.MAX_VALUE)natural=Math.max(natural,low);
                }
                if(pools<4){reason="room";break;}
                if(!fp.insideChunk(bx,bz)){reason="chunk";continue;}
                boolean overlap=false;for(var other:feet)if(fp.shares(other)){overlap=true;break;}
                if(overlap){reason="overlap";continue;}
                if(natural<prev.surfaceY()-(lowerNatural?1:0)||natural>prev.surfaceY()+2){reason="step";break;}
                int surface=Math.max(natural,prev.surfaceY()+1);
                var accept=new Basin(candidate.id(),bx,bz,surface,candidate.radiusX(),candidate.radiusZ(),candidate.phase());
                basins.add(accept);feet.add(fp);prev=accept;if(log.firstS<0)log.firstS=s;
                s+=accept.reach();accepted=true;break;
            }
            if(!accepted)switch(reason){case "chunk"->log.chunk++;case "overlap"->log.overlap++;case "step"->log.step++;default->log.room++;}
        }
    }

    private static Network generatedNetwork(PlanetModel model,int x,int z,int floor,int halfX,int halfZ,int height,
                                            int pool,double heading,double heat,double district,long seed) {
        var structure=Structure.of(model);var centre=node(model,structure,x,z,floor,2.0,height*.48,heat,district);
        double[] primary=guide(centre.structure,heading,true,1,0),side=guide(centre.structure,heading,false,-primary[1],primary[0]);
        var back=nodeAt(model,structure,centre,-primary[0],-primary[1],halfX*(.72+.18*Noise.unit(seed^11)),1,heat,district);
        var front=nodeAt(model,structure,centre,primary[0],primary[1],halfX*(.88+.22*Noise.unit(seed^12)),2,heat,district);
        double[] continued=alignedGuide(front.structure,primary,true);
        var left=nodeAt(model,structure,centre,side[0],side[1],halfZ*(.80+.30*Noise.unit(seed^14)),1,heat,district);
        var right=nodeAt(model,structure,centre,-side[0],-side[1],halfZ*(.55+.22*Noise.unit(seed^15)),3,heat,district);
        var fractures=new ArrayList<Fracture>();add(fractures,back,centre,seed);add(fractures,centre,front,seed);
        add(fractures,centre,left,seed);add(fractures,centre,right,seed);
        double extension=front.structure.jointIntensity()+front.structure.faultIntensity()+permeability(front.host)*.25;
        if(extension+Noise.unit(seed^13)>.75){var far=nodeAt(model,structure,front,continued[0],continued[1],halfX*(.55+.25*Noise.unit(seed^13)),2,heat,district);add(fractures,front,far,seed);}
        double split=left.structure.jointIntensity()+left.structure.faultIntensity()+heat*.25;
        if(split+Noise.unit(seed^16)>.72){double[] fork=alignedGuide(left.structure,new double[]{-primary[0],-primary[1]},true);
            var spur=nodeAt(model,structure,left,fork[0],fork[1],halfZ*(.62+.24*Noise.unit(seed^16)),2,heat,district);add(fractures,left,spur,seed);}
        if(right.structure.jointIntensity()+district*.2+Noise.unit(seed^17)>1.0){double[] fork=alignedGuide(right.structure,primary,false);
            var spur=nodeAt(model,structure,right,fork[0],fork[1],halfZ*(.5+.2*Noise.unit(seed^18)),1,heat,district);add(fractures,right,spur,seed);}
        var basin=new Basin(0,x,z,floor,Math.min(4.1,pool+.25),Math.min(3.8,pool*.76+.25),Noise.unit(seed^0x51L)*Math.PI*2);
        var log=new StairLog(x,z);
        var basins=stairBasins(fractures,basin,seed,stairMax,stairLowerNatural,stairBothChains,log);
        var sink=stairSink;if(sink!=null)sink.accept(log);
        return new Network(fractures,basins);
    }

    private static Node nodeAt(PlanetModel model,Structure structure,Node from,double dx,double dz,double length,
                               double rise,double heat,double district) {
        double x=from.x+dx*length,z=from.z+dz*length;
        return node(model,structure,x,z,from.floor+rise,1.15,1.65,heat,district);
    }
    private static Node node(PlanetModel model,Structure structure,double x,double z,double floor,double baseWidth,
                             double baseHeight,double heat,double district) {
        var sample=structure.at(x,floor+1,z);var host=model.lithology.unit(x,z,floor);
        double open=.55+.55*sample.jointIntensity()+.35*sample.faultIntensity()+.2*district;
        double permeability=permeability(host);
        return new Node(x,z,floor,Math.max(.8,baseWidth*open*permeability),
                Math.max(1.05,baseHeight*(.72+.25*open+.12*heat)*permeability),sample,host);
    }
    private static double permeability(Lithology.Unit host){return switch(host){case LIMESTONE,KARST,SANDSTONE,CINNABAR->1.18;case MUDSTONE->.82;default->1.0;};}
    private static double[] guide(Structure.Sample sample,double heading,boolean primary,double fallbackX,double fallbackZ) {
        double x=primary?sample.jointPrimaryX():sample.jointSecondaryX(),z=primary?sample.jointPrimaryZ():sample.jointSecondaryZ();
        if(Math.hypot(x,z)<1e-8){x=fallbackX;z=fallbackZ;if(Math.hypot(x,z)<1e-8){x=Math.cos(heading);z=Math.sin(heading);}}
        double n=Math.hypot(x,z);return new double[]{x/n,z/n};
    }
    private static double[] alignedGuide(Structure.Sample sample,double[] incoming,boolean primary) {
        double[] out=guide(sample,Math.atan2(incoming[1],incoming[0]),primary,incoming[0],incoming[1]);
        if(out[0]*incoming[0]+out[1]*incoming[1]<0){out[0]=-out[0];out[1]=-out[1];}return out;
    }
    private static Fracture fracture(int id,Node a,Node b,long seed) {
        double strength=a.structure==null||b.structure==null?.65:
                Math.max(a.structure.jointIntensity(),b.structure.jointIntensity());
        return new Fracture(id,a.x,a.z,b.x,b.z,a.floor,b.floor,a.width,b.width,a.height,b.height,
                a.host,strength,Noise.unit(seed^(long)id*0x9E3779B97F4A7C15L)*Math.PI*2);
    }
    private static void add(List<Fracture> fractures,Node a,Node b,long seed){fractures.add(fracture(fractures.size(),a,b,seed));}

    private final PlanetModel model;
    private final List<Chamber> chambers;
    private final Map<Long,int[]> bins;
    private final QuicksilverRegions regions;
    private final int[] galleryRegion;
    private final String census;

    public static MercuryCaves of(PlanetModel model){return model.mercuryCaves();}

    MercuryCaves(PlanetModel model) {
        this.model=Objects.requireNonNull(model);var grid=model.grid;int sea=model.config.seaLevel();
        // The regions are sited first (R.2); the fault galleries are their hearts (R.3), sited inside them.
        regions=QuicksilverRegions.of(model);
        var heatCache=new HashMap<Integer,double[]>();
        var placed=new ArrayList<Chamber>();var owner=new ArrayList<Integer>();int refusedWater=0,refusedDepth=0,refusedSpacing=0,refusedOutline=0,noHeart=0;
        for(var region:regions.regions()) {
            int want=1+(region.radius>=QuicksilverRegions.SECOND_HEART_R?1:0)+(region.radius>=QuicksilverRegions.THIRD_HEART_R?1:0);
            var cells=new ArrayList<QuicksilverRegions.Stat>();
            for(var s:regions.stats().values())
                if(region.q(s.x(),s.z())<=HEART_Q&&heart(model.geology.province(s.cell()),s.heat(),s.district(),region.promoted))cells.add(s);
            cells.sort(Comparator.<QuicksilverRegions.Stat>comparingDouble(QuicksilverRegions.Stat::score).reversed().thenComparingInt(QuicksilverRegions.Stat::cell));
            int mine=0,attempts=0;
            for(var s:cells) {
                if(mine>=want||attempts>=MAX_ATTEMPTS)break;
                int cell=s.cell();long seed=Noise.mix(model.seed^SALT^(long)cell*0x9E3779B97F4A7C15L);
                double[] block=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
                int x=Math.floorDiv((int)Math.floor(block[0]),16)*16+8,z=Math.floorDiv((int)Math.floor(block[1]),16)*16+8;
                if(region.q(x,z)>HEART_Q){refusedOutline++;continue;}
                boolean near=false;for(var other:placed)if(Math.hypot(other.x-x,other.z-z)<HEART_SPACING){near=true;break;}
                if(near){refusedSpacing++;continue;}
                attempts++;
                var column=model.column(x,z);if(column.height()<=sea+12||Double.isFinite(column.water())){refusedWater++;continue;}
                int halfX=11+(int)Math.floor(5*Noise.unit(seed^2)),halfZ=7+(int)Math.floor(4*Noise.unit(seed^3));
                int height=9+(int)Math.floor(5*Noise.unit(seed^4)),pool=3+(int)Math.floor(2*Noise.unit(seed^5));
                int floor=(int)Math.floor(column.height())-ROOF_MIN-height-(int)Math.floor(17*Noise.unit(seed^6));
                if(floor<MIN_FLOOR_Y){refusedDepth++;continue;}
                var fabric=Structure.of(model).at(x,floor+height*.5,z);
                double heading=fabric.faulted()?Math.atan2(fabric.faultZ(),fabric.faultX())
                        :fabric.bedValid()?Math.atan2(fabric.strikeZ(),fabric.strikeX()):Noise.unit(seed^7)*Math.PI*2;
                var chamber=new Chamber(placed.size(),cell,x,z,floor,halfX,halfZ,height,pool,heading,s.heat(),s.district(),seed,model);
                int lower=burialAdjustment(chamber);if(lower==Integer.MAX_VALUE){refusedWater++;continue;}
                if(lower>0)chamber=chamber.translated(-lower,model);
                if(chamber.minY<MIN_FLOOR_Y||!buriedDryFootprint(chamber)){refusedDepth++;continue;}
                placed.add(chamber);owner.add(region.id);mine++;
            }
            if(mine==0)noHeart++;
        }
        chambers=List.copyOf(placed);bins=index(chambers);galleryRegion=owner.stream().mapToInt(Integer::intValue).toArray();
        census=String.format(Locale.ROOT,"%d fault galleries in %d quicksilver regions (%d without a heart); refused water %d, depth %d, spacing %d, outline %d; %s",
                chambers.size(),regions.regions().size(),noHeart,refusedWater,refusedDepth,refusedSpacing,refusedOutline,regions.census());
    }
    /** The ground a heart gallery may stand on: warm dry cinnabar country or a young volcano's flank (the regions' two main sitings); a strict region also keeps the district bar. */
    static boolean heart(Geology.Province province,double heat,double district,boolean promoted) {
        return (province==Geology.Province.CINNABAR||province==Geology.Province.VOLCANIC)&&heat>=HEAT_BAR&&(promoted||district>=DISTRICT_BAR);
    }
    static boolean qualifies(Geology.Province province,double height,int sea,double heat,double district) {
        return province==Geology.Province.CINNABAR&&Double.isFinite(height)&&Double.isFinite(heat)&&Double.isFinite(district)
                &&height>sea+12&&heat>=HEAT_BAR&&district>=DISTRICT_BAR;
    }

    /** Small exact-volume constructor used by the block adapter's in-memory tests. */
    public MercuryCaves(List<Chamber> chambers) {
        this(chambers,QuicksilverRegions.EMPTY);
    }
    /** Fixture constructor with regions: exact galleries and an explicit region list, no planet. */
    public MercuryCaves(List<Chamber> chambers,QuicksilverRegions regions) {
        model=null;this.chambers=List.copyOf(chambers);bins=index(this.chambers);this.regions=Objects.requireNonNull(regions);
        galleryRegion=new int[this.chambers.size()];Arrays.fill(galleryRegion,-1);census="fixture:"+chambers.size();
    }
    private static Map<Long,int[]> index(List<Chamber> chambers) {
        var building=new HashMap<Long,List<Integer>>();
        for(int id=0;id<chambers.size();id++) {var c=chambers.get(id);
            for(int bz=Math.floorDiv(c.minZ,BIN);bz<=Math.floorDiv(c.maxZ,BIN);bz++)for(int bx=Math.floorDiv(c.minX,BIN);bx<=Math.floorDiv(c.maxX,BIN);bx++)
                building.computeIfAbsent(key(bx,bz),ignored->new ArrayList<>()).add(id);
        }
        var out=new HashMap<Long,int[]>();for(var entry:building.entrySet())out.put(entry.getKey(),entry.getValue().stream().mapToInt(Integer::intValue).toArray());
        return Map.copyOf(out);
    }
    /** Every roof column stays under dry ground; checking only the centre let a rotated gallery breach a steep slope. */
    private boolean buriedDryFootprint(Chamber chamber) {
        for(int z=chamber.minZ;z<=chamber.maxZ;z++)for(int x=chamber.minX;x<=chamber.maxX;x++) {
            if(!chamber.coversColumn(x,z))continue;var column=model.column(x,z);
            if(Double.isFinite(column.water())||column.height()-chamber.maxY<ROOF_MIN)return false;
        }
        return true;
    }
    /** Fits the whole branched footprint below its lowest dry terrain column before rejecting a mountainous site. */
    private int burialAdjustment(Chamber chamber) {
        int down=0;
        for(int z=chamber.minZ;z<=chamber.maxZ;z++)for(int x=chamber.minX;x<=chamber.maxX;x++) {
            if(!chamber.coversColumn(x,z))continue;var column=model.column(x,z);
            if(Double.isFinite(column.water()))return Integer.MAX_VALUE;
            down=Math.max(down,(int)Math.ceil(chamber.maxY+ROOF_MIN-column.height()));
        }
        return Math.max(0,down);
    }
    private static long key(int x,int z){return (long)x<<32^(z&0xffffffffL);}

    public List<Chamber> chambers(){return chambers;}
    public String census(){return census;}
    public QuicksilverRegions regions(){return regions;}
    /** The region a gallery is the heart of (its index in {@link QuicksilverRegions#regions()}), or -1 for a fixture. */
    public int regionOfGallery(int galleryId){return galleryRegion[galleryId];}
    /** The hook gate: a heart gallery reaches this chunk, or a region's outline does. */
    public boolean touches(int minX,int minZ){return !in(minX,minZ).isEmpty()||regions.touches(minX,minZ);}
    /** Membership in a quicksilver region in [0,1] (see {@link QuicksilverRegions#membership}). */
    public double membership(int x,int y,int z){return regions.membership(x,y,z);}
    public List<Chamber> in(int minX,int minZ) {
        var ids=new LinkedHashSet<Integer>();
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) {
            int[] found=bins.get(key(bx,bz));if(found!=null)for(int id:found)ids.add(id);
        }
        if(ids.isEmpty())return List.of();var out=new ArrayList<Chamber>();
        for(int id:ids){var c=chambers.get(id);if(c.maxX>=minX&&c.minX<=minX+15&&c.maxZ>=minZ&&c.minZ<=minZ+15)out.add(c);}
        return List.copyOf(out);
    }
    /** The biome claim: a heart gallery's own void, or inside a quicksilver region (membership >= .5). */
    public boolean claims(int x,int y,int z){return galleryClaims(x,y,z)||regions.claims(x,y,z);}
    /** A heart gallery's own air and pool only: what the cave registry's claims, owns and hollow spans mean. */
    public boolean galleryClaims(int x,int y,int z){for(var c:in(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16))if(c.claims(x,y,z))return true;return false;}
    /** A basin footprint (pool, ring, lip, floor band) of a heart gallery: the region pass skips these cells. */
    public boolean galleryOwns(int x,int y,int z){for(var c:in(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16))if(c.footprintOwns(x,y,z))return true;return false;}
    public boolean owns(int x,int y,int z){for(var c:in(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16))if(c.owns(x,y,z))return true;return false;}
    /** The earlier-claiming authored cave systems the region pass never dresses (R.4 skips), reduced to the ones reaching this chunk. */
    public List<CaveRegistry.System> rivals(int minX,int minZ) {
        if(model==null)return List.of();
        var registry=CaveRegistry.of(model);var out=new ArrayList<CaveRegistry.System>();
        for(var type:RIVALS){var system=registry.system(type);if(system!=null&&system.touches(minX,minZ))out.add(system);}
        return out;
    }
    private static final List<CaveRegistry.Type> RIVALS=List.of(CaveRegistry.Type.CAVE_RIVER,CaveRegistry.Type.CRYSTAL_CAVE,
            CaveRegistry.Type.ICE_CAVE,CaveRegistry.Type.LAVA_TUBE,CaveRegistry.Type.SALT_CAVE,CaveRegistry.Type.TIANKENG,CaveRegistry.Type.ANCHIALINE);
}
