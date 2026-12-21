package org.realisticworldgen.planet;

import java.util.*;

/** R212. Bioluminescent bays: Mosquito Bay on Vieques, Laguna Grande at Fajardo. Warm, shallow water held behind a narrow
 *  mouth, where a dinoflagellate bloom stays in the bay instead of being washed out to sea, so that everything moving
 *  through the water at night leaves a trail of blue light.
 *
 *  THE CAUSE. Three conditions make one, and each is read from a field the model already has:
 *  <ul>
 *  <li>WARM water: the sea-level temperature the circulation warms or cools ({@link PlanetModel#temperature}, which carries
 *      {@link OceanCirculation#warmth}), at or over {@link #WARM};</li>
 *  <li>SHELTER: a coast whose measured wave fetch ({@link Coasts#exposure}) is low, or that a barrier, a spit or a lagoon
 *      form of the coast classes shelters ({@link ShoreForms.Cover}), and on it a bay whose mouth is narrow against its
 *      width, so the tide exchanges little of its water. The mouth is what holds the plankton in: a bay open along its
 *      whole width is flushed every tide, however warm it is;</li>
 *  <li>SHALLOW water, a metre or a few deep over nearly all of the bay (bathymetry, the columns' own depth), where the bloom
 *      is concentrated and the water warms.</li>
 *  </ul>
 *  And three that unmake one, each read the same way: a river's channel through the water or a delta's distributaries,
 *  which flush the bay with fresh water; a long inlet rather than a basin, which the tide runs the length of; and water
 *  that reaches no sea, a hollow the sampler floods behind the shore. Mangroves on the fringe are what feed the bloom in
 *  both Puerto Rican bays; they are not required, because the wetland field already puts them on exactly this kind of
 *  shore where it is warm enough, and the census reports how much of each bay's fringe they hold.
 *
 *  THE SEARCH. A bay is a shape of the water at block scale, not a coarse cell: a mouth forty blocks wide is a fraction of
 *  a cell on every preset but the smallest. So the coarse fields only say where to look ({@link #candidate}), grown by a
 *  cell and joined into clusters on one face. In a cluster, columns are read on a lattice and the Euclidean distance to the
 *  nearest ground is taken over the water; the bays are read off that distance field as a merge tree, the way a watershed
 *  reads basins off a height field. Taking the water from widest to narrowest, a pool of wide water meets the rest where
 *  the channel between them is narrowest: that saddle is its MOUTH and the distance there its half-width. A pool is a
 *  candidate when its widest water is {@link #ENCLOSURE} times its mouth.
 *
 *  Its water is then found block-true ({@link #flood}): flooded from the pool through real sea-water columns on the lattice
 *  of quart centres, every step between two of them through water too, so no strip of ground narrower than the lattice is
 *  stepped over, and blocked only by a disc of the channel round the mouth. Where the flood gets out another way, the
 *  narrowest point of the way out is a further mouth if it is narrow enough, up to {@link #MOUTHS}. The disc is shared
 *  between the bay and the sea by which of the two reaches each of its points first along a path whose steps cost a little
 *  more or less by a field a few blocks across, so the bay's line crosses the channel near its narrowest and wanders. Pools
 *  sharing one mouth are one bay, and a pool nested in a bay that qualifies is part of it. Last, the bay must meet the sea
 *  inside a disc, and the water beyond must reach open sea through water ({@link Sabkhas#openSea} is where the walk ends).
 *
 *  Presets with cells wider than 64 m are searched twice: first on a lattice scaled to the cell, generously, and then, round
 *  each pool it finds, on the fine lattice; so the cost follows the size of the pools and not the length of the coast.
 *
 *  Nothing here moves a column. The biome source names the bay's water realistic_worldgen:bioluminescent_bay
 *  ({@link #claimsQuart}); the light is the client's, drawn only where something moves through that water in the dark.
 *  Built lazily, a cluster at a time the first time anything asks about ground inside it ({@link #bayAt}), and
 *  deterministically, so the answer at a column never depends on which chunk asked first. */
public final class BioBays {
    /** Sea-level temperature, on the climate table's scale, over which a coast's water is warm enough: inside the table's
     *  warm band (from .2) and past the line where mangroves begin ({@link Wetlands#mangroveShare}, from .24). Mosquito Bay
     *  and Laguna Grande are tropical, but Pyrodinium bahamense, their dinoflagellate, blooms from the Caribbean to the
     *  subtropical lagoons of Florida, and a line at the mangroves' full share (.45) left every preset but MEDIUM without a
     *  bay, the rest turned down for nothing but being subtropical. */
    public static final double WARM=.3;
    /** Coarse wave exposure, the share of open fetch, under which a coast is sheltered. The measured p50 on a coast is .40. */
    public static final double SHELTERED=.35;
    /** Metres of water over a coarse cell beyond which its coast is not shallow enough to hold a bay. */
    public static final double COARSE_DEPTH=12;
    /** Widest mouth, in blocks (all of a bay's mouths together), and how many times wider than its mouths a bay's widest
     *  water must be. */
    public static final double MOUTH_MAX=48,ENCLOSURE=2.0;
    /** Narrowest a bay's widest water may be, in blocks: a pool narrower is a creek. */
    public static final double WIDEST_MIN=28;
    /** Least and most water area, in square metres (blocks). */
    public static final double AREA_MIN=3000,AREA_MAX=1.5e6;
    /** Deepest mean water, in metres, and the least; the depth over which water counts as deep, and the most of the bay's
     *  water that may be. Mosquito Bay is under five metres over nearly all of it and Laguna Grande little over one. The
     *  least is under a metre because a column 0.3 m under sea level holds a whole block of water: .7 is a bay mostly a block
     *  or two deep, which a boat crosses and a swimmer wades. */
    public static final double MEAN_DEPTH_MAX=4.5,MEAN_DEPTH_MIN=.7,DEEP=8,DEEP_SHARE_MAX=.15;
    /** Most area a bay may hold for the square of its widest water (a basin, not an inlet), and the most of its water that may
     *  be a river's channel. */
    public static final double COMPACT=5,CHANNEL_SHARE=.15;
    /** Metres of water under which a column the wetland claims stays the mangrove's: the block of water among its roots. */
    public static final double FRINGE=1;
    /** The fine lattice: quart centres, the columns the biome source reads anyway. */
    public static final int STEP=4,OFFSET=2;
    /** Blocks the membership question is asked off a column, at most. */
    static final double JITTER=3;
    private static final byte LAND=0,WATER=1,OPEN=2;
    private static final int BIN=64;
    private static final int[] N8X={1,-1,0,0,1,1,-1,-1},N8Z={0,0,1,-1,1,-1,1,-1};

    /** One bay. {@code x, z} is its widest water and {@code mouthX, mouthZ} the narrowest point of the channel it joins the
     *  sea through; {@code mouth} and {@code widest} are widths in blocks. Its water is kept on the fine lattice. */
    public static final class Bay {
        public final int cluster;
        public final double x,z,mouthX,mouthZ,mouth,widest,area,meanDepth,deepShare,temperature,exposure,fringe;
        /** Share of the bay's water on a river's channel. */
        public double channelShare;
        final int i0,j0,ni,nj;
        /** 0 not water, 1 the bay's water, 2 other water, per fine lattice point from (i0, j0). */
        final byte[] cells;
        /** A water point beyond the mouth, on the sea's side of it. */
        List<Long> sea;
        /** Every narrow place the bay's water leaves through, the first the widest. */
        public List<Mouth> mouths=List.of();
        Bay(int cluster,double x,double z,double mouthX,double mouthZ,double mouth,double widest,double area,double meanDepth,
            double deepShare,double temperature,double exposure,double fringe,int i0,int j0,int ni,int nj,byte[] cells) {
            this.cluster=cluster;this.x=x;this.z=z;this.mouthX=mouthX;this.mouthZ=mouthZ;this.mouth=mouth;this.widest=widest;
            this.area=area;this.meanDepth=meanDepth;this.deepShare=deepShare;this.temperature=temperature;this.exposure=exposure;
            this.fringe=fringe;this.i0=i0;this.j0=j0;this.ni=ni;this.nj=nj;this.cells=cells;
        }
        public int minX() {return i0*STEP+OFFSET;}
        public int minZ() {return j0*STEP+OFFSET;}
        public int maxX() {return (i0+ni-1)*STEP+OFFSET;}
        public int maxZ() {return (j0+nj-1)*STEP+OFFSET;}
        /** Whether a column's water, if it is water, is this bay's: the nearest water lattice point round it is. */
        public boolean member(int blockX,int blockZ) {
            if(blockX<minX()-STEP||blockX>maxX()+STEP||blockZ<minZ()-STEP||blockZ>maxZ()+STEP) return false;
            // Asked a few blocks off the column, by a field about ten blocks across, so the line where the bay's water meets the
            // sea's wanders at block scale instead of following the lattice's four-block staircase (R168). Only which water is
            // the bay's can move: the column must still be water to be claimed.
            double jx=JITTER*Noise.value(0xB10BA7E1L,blockX/9.7,0,blockZ/9.7),jz=JITTER*Noise.value(0xB10BA7E2L,blockX/9.7,0,blockZ/9.7);
            double fi=(blockX+jx-OFFSET)/(double)STEP,fj=(blockZ+jz-OFFSET)/(double)STEP;
            int ci=(int)Math.floor(fi),cj=(int)Math.floor(fj);
            double best=Double.MAX_VALUE;int kind=0;
            for(int dj=-1;dj<=2;dj++) for(int di=-1;di<=2;di++) {
                int li=ci+di-i0,lj=cj+dj-j0;
                if(li<0||lj<0||li>=ni||lj>=nj) continue;
                int k=cells[lj*ni+li];
                if(k==0) continue;
                double d=(ci+di-fi)*(ci+di-fi)+(cj+dj-fj)*(cj+dj-fj);
                if(d<best) {best=d;kind=k;}
            }
            return kind==1;
        }
        /** Whether the fine lattice point nearest a block is this bay's water. */
        boolean holds(long point) {
            int li=(int)(point>>32)-i0,lj=(int)point-j0;
            return li>=0&&lj>=0&&li<ni&&lj<nj&&cells[lj*ni+li]==1;
        }
    }

    /** A connected run of grown candidate cells on one face, and the block box the search reads. */
    static final class Cluster {
        final int id,face,minX,minZ,maxX,maxZ,cells;
        volatile List<Bay> bays;
        volatile double seconds;
        Cluster(int id,int face,int minX,int minZ,int maxX,int maxZ,int cells) {
            this.id=id;this.face=face;this.minX=minX;this.minZ=minZ;this.maxX=maxX;this.maxZ=maxZ;this.cells=cells;
        }
    }

    private final PlanetModel model;
    private final int sea;
    /** Cluster id of every coarse cell the search reads, or -1. */
    private final int[] clusterOf;
    private final List<Cluster> clusters;
    private final Map<Long,int[]> bins=new HashMap<>();
    /** Lattice step of the first search, in blocks. */
    final int coarseStep;

    public static BioBays of(PlanetModel model) {return model.bioBays();}

    BioBays(PlanetModel model) {
        this.model=model;var grid=model.grid;sea=model.config.seaLevel();int n=grid.n,count=grid.count;
        coarseStep=STEP*(int)Math.max(1,Math.round(model.config.cellWidth()/64));
        boolean[] grown=new boolean[count];
        for(int i=0;i<count;i++) {
            if(!candidate(model,i)) continue;
            int face=grid.face(i),x=grid.x(i),z=grid.z(i);
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int gx=x+dx,gz=z+dz;
                if(gx>=0&&gz>=0&&gx<n&&gz<n) grown[grid.index(face,gx,gz)]=true;
            }
        }
        // Joined on one face and never across a bounded or wrapped edge, so a cluster's block box is one piece of ground.
        clusterOf=new int[count];Arrays.fill(clusterOf,-1);
        var list=new ArrayList<Cluster>();int[] queue=new int[count];
        for(int i=0;i<count;i++) {
            if(!grown[i]||clusterOf[i]>=0) continue;
            int id=list.size(),face=grid.face(i),head=0,tail=0;queue[tail++]=i;clusterOf[i]=id;
            double minX=Double.MAX_VALUE,minZ=Double.MAX_VALUE,maxX=-Double.MAX_VALUE,maxZ=-Double.MAX_VALUE;
            while(head<tail) {
                int at=queue[head++],x=grid.x(at),z=grid.z(at);
                for(int c=0;c<4;c++) {
                    double[] b=grid.block(face,x+(c%2==0?-.5:.5),z+(c<2?-.5:.5));
                    minX=Math.min(minX,b[0]);maxX=Math.max(maxX,b[0]);minZ=Math.min(minZ,b[1]);maxZ=Math.max(maxZ,b[1]);
                }
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int gx=x+dx,gz=z+dz;
                    if(gx<0||gz<0||gx>=n||gz>=n) continue;
                    int to=grid.index(face,gx,gz);
                    if(grown[to]&&clusterOf[to]<0) {clusterOf[to]=id;queue[tail++]=to;}
                }
            }
            var cluster=new Cluster(id,face,(int)Math.floor(minX),(int)Math.floor(minZ),(int)Math.ceil(maxX),(int)Math.ceil(maxZ),tail);
            list.add(cluster);
            // Binned with a margin, because a bay's water can reach a little past the cells that found it.
            int pad=16*STEP;
            for(int bz=Math.floorDiv(cluster.minZ-pad,BIN);bz<=Math.floorDiv(cluster.maxZ+pad,BIN);bz++)
                for(int bx=Math.floorDiv(cluster.minX-pad,BIN);bx<=Math.floorDiv(cluster.maxX+pad,BIN);bx++) {
                    long key=key(bx,bz);int[] held=bins.get(key);
                    if(held==null) bins.put(key,new int[]{id});
                    else {held=Arrays.copyOf(held,held.length+1);held[held.length-1]=id;bins.put(key,held);}
                }
        }
        clusters=List.copyOf(list);
    }

    /** Whether a coarse cell is a place a bay is looked for: sea within two cells of land, warm, sheltered and shallow. */
    public static boolean candidate(PlanetModel model,int cell) {
        var grid=model.grid;int sea=model.config.seaLevel();
        float h=model.height(cell);
        if(h>sea||sea-h>COARSE_DEPTH||model.temperature(cell)<WARM) return false;
        boolean land=false,barrier=false;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            int at=grid.neighbor(cell,dx,dz);
            land|=model.height(at)>sea;
            barrier|=model.shoreForms.cover(at)==ShoreForms.Cover.BAR;
        }
        if(!land) return false;
        // Sheltered by the coast itself, or by the landform the coast classes name: water behind a barrier or a spit, which is
        // exactly where the coarse fetch, measured on the coarse land, sees an open coast.
        return model.coasts.exposure(cell)<=SHELTERED||barrier||model.shoreForms.cover(cell)==ShoreForms.Cover.LAGOON
                ||model.coasts.has(cell,Coasts.Form.LAGOON)||model.coasts.has(cell,Coasts.Form.COVE);
    }
    /** Sea water at a column: under sea level, holding the sea's water rather than a lake's or a river's standing above it,
     *  and off a river's channel, whose water is the river's. */
    public static boolean water(PlanetModel.Sample s,int sea) {
        return s.height()<sea&&Double.isFinite(s.water())&&s.water()<=sea+.01&&s.channelDistance()>=1;
    }

    // ---- Finding pools: a distance field over a lattice, and its merge tree ----

    /** A block of lattice points, (i, j) at block (ox + i step, oz + j step), each ground, water or open water. Outside the
     *  cluster's cells a point is not read: coarse sea there is open water, coarse land is ground. */
    private final class Lattice {
        final Cluster cluster;final Reader reader;final int ox,oz,step,ni,nj;
        final byte[] kind;final float[] dist;
        Lattice(Reader reader,int ox,int oz,int step,int ni,int nj) {
            this.reader=reader;this.cluster=reader.cluster;this.ox=ox;this.oz=oz;this.step=step;this.ni=ni;this.nj=nj;
            kind=new byte[ni*nj];dist=new float[ni*nj];
            for(int j=0;j<nj;j++) for(int i=0;i<ni;i++) kind[j*ni+i]=read(ox+i*step,oz+j*step);
            distance();
        }
        private byte read(int bx,int bz) {
            var grid=model.grid;
            if(model.config.topology()==PlanetConfig.Topology.BOUNDED&&(Math.abs(bx)>=model.config.side()/2||Math.abs(bz)>=model.config.side()/2)) return OPEN;
            int cell=grid.cellAt(bx,bz);
            boolean inside=clusterOf[cell]==cluster.id;
            if(model.config.topology()==PlanetConfig.Topology.CUBE&&grid.facePoint(bx,bz).face()!=cluster.face) inside=false;
            if(!inside) return model.height(cell)<=sea?OPEN:LAND;
            long p=pointAt(bx,bz);
            return Float.isInfinite(reader.depth(p))||!reader.wet(p)?LAND:WATER;
        }
        /** Exact Euclidean distance to the nearest ground point, in lattice steps. */
        private void distance() {
            int m=Math.max(ni,nj);float inf=1e12F;
            float[] f=new float[m],d=new float[m],zz=new float[m+1];int[] v=new int[m];
            for(int k=0;k<kind.length;k++) dist[k]=kind[k]==LAND?0:inf;
            for(int i=0;i<ni;i++) {
                for(int j=0;j<nj;j++) f[j]=dist[j*ni+i];
                edt(f,nj,d,v,zz);
                for(int j=0;j<nj;j++) dist[j*ni+i]=d[j];
            }
            for(int j=0;j<nj;j++) {
                for(int i=0;i<ni;i++) f[i]=dist[j*ni+i];
                edt(f,ni,d,v,zz);
                for(int i=0;i<ni;i++) dist[j*ni+i]=(float)Math.sqrt(d[i]);
            }
        }
        boolean border(int k) {int i=k%ni,j=k/ni;return i==0||j==0||i==ni-1||j==nj-1;}
        /** The index of the lattice point nearest a block, or -1 off the lattice. */
        int index(int bx,int bz) {
            int i=Math.round((bx-ox)/(float)step),j=Math.round((bz-oz)/(float)step);
            return i<0||j<0||i>=ni||j>=nj?-1:j*ni+i;
        }
        int bx(int k) {return ox+(k%ni)*step;}
        int bz(int k) {return oz+(k/ni)*step;}
        /** Width in blocks of water whose distance to ground is d lattice steps. */
        double width(double d) {return Math.max(step,(2*d-1)*step);}
    }
    /** Felzenszwalb and Huttenlocher's lower envelope of parabolas: the 1-D squared distance transform. */
    private static void edt(float[] f,int n,float[] d,int[] v,float[] z) {
        int k=0;v[0]=0;z[0]=-Float.MAX_VALUE;z[1]=Float.MAX_VALUE;
        for(int q=1;q<n;q++) {
            float s=((f[q]+q*q)-(f[v[k]]+v[k]*v[k]))/(2f*q-2f*v[k]);
            while(s<=z[k]) {k--;s=((f[q]+q*q)-(f[v[k]]+v[k]*v[k]))/(2f*q-2f*v[k]);}
            k++;v[k]=q;z[k]=s;z[k+1]=Float.MAX_VALUE;
        }
        k=0;
        for(int q=0;q<n;q++) {
            while(z[k+1]<q) k++;
            d[q]=(q-v[k])*(q-v[k])+f[v[k]];
        }
    }

    /** A pool the merge tree found: its widest point, the saddle it met other water at (-1 for water that met none), the
     *  distance there, how many points of wide water it held, and whether that water ever reaches open water. */
    private record Pool(int peak,int saddle,float level,int size,boolean closed) {}

    /** Every pool whose widest water is at least {@code ratio} times its mouth and at least {@code widest} blocks, with a
     *  mouth of at most {@code mouth} blocks; with {@code closedArea} over zero, also every body of water of at least that
     *  many square blocks that meets no open water on the lattice, whose mouth, if it has one, is narrower than a step. */
    private List<Pool> pools(Lattice l,double mouth,double ratio,double widest,double closedArea) {
        int total=l.kind.length,wet=0;
        for(byte b:l.kind) if(b!=LAND) wet++;
        long[] order=new long[wet];int w=0;
        // Distances are never negative, so their float bits sort as the values do.
        for(int k=0;k<total;k++) if(l.kind[k]!=LAND) order[w++]=((long)Float.floatToIntBits(l.dist[k])<<32)|k;
        Arrays.sort(order);
        int[] parent=new int[total],peak=new int[total],size=new int[total];boolean[] open=new boolean[total];
        Arrays.fill(parent,-1);
        var pending=new ArrayList<int[]>();
        for(int o=wet-1;o>=0;o--) {
            int p=(int)(order[o]&0xFFFFFFFFL);float level=l.dist[p];
            parent[p]=p;peak[p]=p;size[p]=1;open[p]=l.kind[p]==OPEN||l.border(p);
            int pi=p%l.ni,pj=p/l.ni;
            for(int d=0;d<8;d++) {
                int qi=pi+N8X[d],qj=pj+N8Z[d];
                if(qi<0||qj<0||qi>=l.ni||qj>=l.nj) continue;
                int q=qj*l.ni+qi;
                if(parent[q]<0) continue;
                int ra=find(parent,p),rb=find(parent,q);
                if(ra==rb) continue;
                for(int side=0;side<2;side++) {
                    int x=side==0?ra:rb,y=side==0?rb:ra;
                    if(open[x]) continue;
                    float px=l.dist[peak[x]],py=l.dist[peak[y]];
                    // The narrower of two pools is the one that has met its mouth; open water never has.
                    if(!(open[y]||py>px||py==px&&size[y]>size[x])) continue;
                    if(l.width(level)>mouth||l.width(px)<widest||l.width(px)<ratio*l.width(level)) continue;
                    pending.add(new int[]{peak[x],p,Float.floatToIntBits(level),size[x]});
                }
                int big=size[ra]>=size[rb]?ra:rb,small=big==ra?rb:ra;
                parent[small]=big;size[big]+=size[small];open[big]|=open[small];
                if(l.dist[peak[small]]>l.dist[peak[big]]) peak[big]=peak[small];
            }
        }
        var out=new ArrayList<Pool>();
        for(int[] e:pending) out.add(new Pool(e[0],e[1],Float.intBitsToFloat(e[2]),e[3],!open[find(parent,e[0])]));
        if(closedArea>0) {
            var seen=new HashSet<Integer>();
            for(int k=0;k<total;k++) {
                if(parent[k]<0) continue;
                int r=find(parent,k);
                if(open[r]||!seen.add(r)||size[r]*(double)l.step*l.step<closedArea) continue;
                out.add(new Pool(peak[r],-1,0,size[r],true));
            }
        }
        return out;
    }
    private static int find(int[] parent,int k) {
        while(parent[k]!=k) {parent[k]=parent[parent[k]];k=parent[k];}
        return k;
    }
    /** The block box of a pool's water on a coarse lattice, as the points nearer through the water to its wide core than to
     *  any other wide water; null if the core reaches open water. Only a box for the fine search to read. */
    private int[] box(Lattice l,Pool b) {
        int total=l.kind.length;
        byte[] label=new byte[total];int[] queue=new int[total];int head=0,tail=0;
        float level=b.saddle()<0?-1:b.level();
        label[b.peak()]=1;queue[tail++]=b.peak();
        while(head<tail) {
            int at=queue[head++],ai=at%l.ni,aj=at/l.ni;
            if(l.kind[at]==OPEN||l.border(at)) return null;
            for(int d=0;d<8;d++) {
                int qi=ai+N8X[d],qj=aj+N8Z[d];
                if(qi<0||qj<0||qi>=l.ni||qj>=l.nj) continue;
                int q=qj*l.ni+qi;
                if(label[q]!=0||l.kind[q]==LAND||l.dist[q]<=level) continue;
                label[q]=1;queue[tail++]=q;
            }
        }
        int core=tail;
        if(level>=0) {
            head=0;tail=0;int[] front=new int[total];
            for(int k=0;k<total;k++) if(label[k]==0&&l.kind[k]!=LAND&&l.dist[k]>level) {label[k]=2;front[tail++]=k;}
            for(int k=0;k<core;k++) front[tail++]=queue[k];
            while(head<tail) {
                int at=front[head++],ai=at%l.ni,aj=at/l.ni;
                for(int d=0;d<4;d++) {
                    int qi=ai+N8X[d],qj=aj+N8Z[d];
                    if(qi<0||qj<0||qi>=l.ni||qj>=l.nj) continue;
                    int q=qj*l.ni+qi;
                    if(label[q]!=0||l.kind[q]==LAND) continue;
                    label[q]=label[at];front[tail++]=q;
                }
            }
        }
        int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
        for(int k=0;k<total;k++) if(label[k]==1) {
            minX=Math.min(minX,l.bx(k));maxX=Math.max(maxX,l.bx(k));minZ=Math.min(minZ,l.bz(k));maxZ=Math.max(maxZ,l.bz(k));
        }
        return new int[]{minX,minZ,maxX,maxZ};
    }

    // ---- A pool's water, block-true ----

    /** Fine lattice reads for one cluster's search, each column read once. */
    private final class Reader {
        final Cluster cluster;
        final Points held=new Points();
        Reader(Cluster cluster) {this.cluster=cluster;}
        /** Depth of the sea's water at a point, NaN for ground, infinity off the cluster's face, where nothing may be flooded into.
         *  A river's channel where it meets the sea is water like the rest: counted as ground it walled off stretches of open sea
         *  as false pools, and the shape of a body of water is its water's. A bay made mostly of channel is a river, and
         *  {@link #measure} turns it down. */
        float depth(long point) {float v=raw(point);return v<0?-v-1:v;}
        /** Whether a point is sea water on a river's channel. */
        boolean channel(long point) {return raw(point)<0;}
        /** As {@link #depth}, but a channel's sea water as minus one less its depth. */
        float raw(long point) {
            float d=held.get(point);
            if(!Float.isNaN(d)||held.has(point)) return d;
            int bx=(int)(point>>32)*STEP+OFFSET,bz=(int)point*STEP+OFFSET;
            float v=Float.NaN;
            if(model.config.topology()==PlanetConfig.Topology.BOUNDED&&(Math.abs(bx)>=model.config.side()/2||Math.abs(bz)>=model.config.side()/2)) v=Float.POSITIVE_INFINITY;
            else if(model.config.topology()==PlanetConfig.Topology.CUBE&&model.grid.facePoint(bx,bz).face()!=cluster.face) v=Float.POSITIVE_INFINITY;
            else {
                var s=model.column(bx,bz);
                if(s.height()<sea&&Double.isFinite(s.water())&&s.water()<=sea+.01) v=s.channelDistance()>=1?(float)(sea-s.height()):(float)(s.height()-sea-1);
            }
            held.put(point,v);
            return v;
        }
        /** Water a bay may be made of: the sea's water, and a river's channel only where it runs beside that water (a creek
         *  crossing a lagoon), never up its own valley, so a river is neither a way out of a bay nor a bay of its own. */
        boolean wet(long point) {
            float v=raw(point);
            if(Float.isNaN(v)) return false;
            if(v>=0) return true;
            for(int d=0;d<8;d++) if(raw(point(pi(point)+N8X[d],pj(point)+N8Z[d]))>=0) return true;
            return false;
        }
        /** Whether the water at a point reaches open sea: a best-first walk through sea water toward the nearest coarse cell of
         *  sea with sea all round it ({@link Sabkhas#openSea}), giving up after {@link #REACH} points. Water that far from open
         *  sea through a channel this narrow is not the sea a bay opens on. */
        private final Points between=new Points();
        /** Whether the three columns between two neighbouring lattice points are sea water too, so a step is a real path of water
         *  and a strip of ground narrower than the lattice is never stepped over. */
        boolean crossing(long a,long b) {
            int ax=pi(a)*STEP+OFFSET,az=pj(a)*STEP+OFFSET,sx=Integer.signum(pi(b)-pi(a)),sz=Integer.signum(pj(b)-pj(a));
            for(int k=1;k<STEP;k++) {
                long key=point(ax+sx*k,az+sz*k);
                float v=between.get(key);
                if(Float.isNaN(v)&&!between.has(key)) {
                    var c=model.column(ax+sx*k,az+sz*k);
                    v=c.height()<sea&&Double.isFinite(c.water())&&c.water()<=sea+.01?1:0;
                    between.put(key,v);
                }
                if(v==0) return false;
            }
            return true;
        }
        boolean open(long start) {return open(start,REACH);}
        boolean open(long start,int reach) {
            if(Float.isNaN(raw(start))||Float.isInfinite(raw(start))) return false;
            var sabkhas=Sabkhas.of(model);
            var queue=new PriorityQueue<long[]>((a,b)->Long.compare(a[1],b[1]));var seen=new Points();
            queue.add(new long[]{start,0});seen.put(start,0);
            while(!queue.isEmpty()) {
                long at=queue.poll()[0];int bx=pi(at)*STEP+OFFSET,bz=pj(at)*STEP+OFFSET;
                if(sabkhas.openSea(bx,bz)) return true;
                if(seen.size()>reach) return false;
                for(int d=0;d<4;d++) {
                    long q=point(pi(at)+N4I[d],pj(at)+N4J[d]);
                    if(seen.has(q)) continue;
                    seen.put(q,0);
                    // The way to open sea may pass a river's mouth: a channel's water joins the sea as the sea flood reads it.
                    float depth=raw(q);
                    if(Float.isNaN(depth)||Float.isInfinite(depth)||!crossing(at,q)) continue;
                    queue.add(new long[]{q,(long)sabkhas.toOpenSea(pi(q)*STEP+OFFSET,pj(q)*STEP+OFFSET)});
                }
            }
            return false;
        }
    }
    /** Lattice points the open-sea walk may visit before it gives up: a channel about 64 blocks wide and three kilometres long. */
    static final int REACH=50_000;
    /** Lattice points the walk may visit from water closed on the coarse lattice before it is taken for a flooded hollow. */
    static final int CLOSED_REACH=6_000;
    /** A map from lattice point to float, open-addressed, without a box per entry: a search holds hundreds of thousands. */
    private static final class Points {
        private long[] keys=new long[1<<12];private float[] values=new float[1<<12];private boolean[] used=new boolean[1<<12];private int size;
        int size() {return size;}
        private int slot(long key) {
            int mask=keys.length-1,s=(int)(Noise.mix(key)&mask);
            while(used[s]&&keys[s]!=key) s=(s+1)&mask;
            return s;
        }
        boolean has(long key) {return used[slot(key)];}
        float get(long key) {int s=slot(key);return used[s]?values[s]:Float.NaN;}
        void put(long key,float value) {
            int s=slot(key);
            if(!used[s]) {
                if(++size*2>keys.length) {grow();s=slot(key);}
                used[s]=true;keys[s]=key;
            }
            values[s]=value;
        }
        private void grow() {
            long[] k=keys;float[] v=values;boolean[] u=used;
            keys=new long[k.length*2];values=new float[k.length*2];used=new boolean[k.length*2];
            for(int i=0;i<k.length;i++) if(u[i]) {int s=slot(k[i]);used[s]=true;keys[s]=k[i];values[s]=v[i];}
        }
    }
    static long point(int i,int j) {return (long)i<<32|(j&0xFFFFFFFFL);}
    static int pi(long point) {return (int)(point>>32);}
    static int pj(long point) {return (int)point;}
    static long pointAt(double bx,double bz) {return point((int)Math.round((bx-OFFSET)/STEP),(int)Math.round((bz-OFFSET)/STEP));}
    private static final int[] N4I={1,-1,0,0},N4J={0,0,1,-1};

    /** A narrow place the bay's water leaves through: the channel's narrowest point and its width in blocks. */
    public record Mouth(double x,double z,double width) {
        double radius() {return width/2+2*STEP;}
    }
    /** The water behind a bay's mouths, and a water point beyond each; or the reason there is none. */
    private record Water(HashSet<Long> points,List<Long> sea,List<Mouth> mouths,int reason) {}
    /** Most mouths one bay may have: Laguna Grande has one channel, and a lagoon with two or three narrow inlets still
     *  exchanges little of its water. */
    static final int MOUTHS=3;

    /** Flood a pool's water from its widest points through sea water, never into the discs of channel round its mouths, and
     *  share each disc out between the pool and the water beyond. Where the flood gets out, past {@code cap} points, the
     *  path it took is followed back and its narrowest point is a further mouth if it is
     *  narrow enough ({@code narrowest} blocks), and the flood is run again. A reason (an index into {@link #REASONS}) instead
     *  of water where it still gets out, or leaves the face (another way out), or finds no water beyond a disc. */
    private Water flood(Reader r,Lattice l,List<long[]> peaks,Mouth first,double narrowest,int cap) {
        var mouths=new ArrayList<Mouth>(List.of(first));
        while(true) {
            var bay=new HashSet<Long>();var queue=new ArrayDeque<Long>();var parent=new HashMap<Long,Long>();
            for(long[] p:peaks) {
                long at=p[0];
                if(inDiscs(at,mouths)||!r.wet(at)||!bay.add(at)) continue;
                queue.add(at);parent.put(at,at);
            }
            if(queue.isEmpty()) return new Water(null,null,null,1);
            var rim=new HashSet<Long>();long escape=Long.MIN_VALUE;
            flood:
            while(!queue.isEmpty()) {
                long at=queue.poll();
                for(int d=0;d<4;d++) {
                    long q=point(pi(at)+N4I[d],pj(at)+N4J[d]);
                    if(bay.contains(q)) continue;
                    float depth=r.depth(q);
                    if(Float.isInfinite(depth)) return new Water(null,null,null,8);
                    if(!r.wet(q)||!r.crossing(at,q)) continue;
                    if(inDiscs(q,mouths)) {rim.add(q);continue;}
                    bay.add(q);queue.add(q);parent.put(q,at);
                    if(bay.size()>cap) {escape=q;break flood;}
                }
            }
            if(escape!=Long.MIN_VALUE) {
                // Back along the way out to the narrowest water on it.
                if(mouths.size()>=MOUTHS) return new Water(null,null,null,8);
                long at=escape,neck=Long.MIN_VALUE;float least=Float.MAX_VALUE;
                while(true) {
                    int k=l.index(pi(at)*STEP+OFFSET,pj(at)*STEP+OFFSET);
                    if(k>=0&&l.kind[k]==WATER&&l.dist[k]<least) {least=l.dist[k];neck=at;}
                    long up=parent.get(at);
                    if(up==at) break;
                    at=up;
                }
                if(neck==Long.MIN_VALUE||l.width(least)>narrowest) return new Water(null,null,null,8);
                mouths.add(new Mouth(pi(neck)*STEP+OFFSET,pj(neck)*STEP+OFFSET,l.width(least)));
                continue;
            }
            // Each disc's water, reached from the sea's side and from the bay's at once; a tie goes to the sea.
            var label=new HashMap<Long,Byte>();var front=new ArrayDeque<Long>();var sea=new ArrayList<Long>();
            for(var m:mouths) {
                double r2=m.radius()*m.radius();
                int ci=(int)Math.round((m.x()-OFFSET)/STEP),cj=(int)Math.round((m.z()-OFFSET)/STEP),span=(int)Math.ceil(m.radius()/STEP)+1;
                long beyond=Long.MIN_VALUE;
                for(int j=cj-span;j<=cj+span;j++) for(int i=ci-span;i<=ci+span;i++) {
                    long q=point(i,j);
                    if(!inDisc(q,m.x(),m.z(),r2)||!r.wet(q)||Float.isInfinite(r.depth(q))) continue;
                    for(int d=0;d<4;d++) {
                        long o=point(i+N4I[d],j+N4J[d]);
                        if(inDiscs(o,mouths)||bay.contains(o)||!r.wet(o)||Float.isInfinite(r.depth(o))||!r.crossing(q,o)) continue;
                        if(!label.containsKey(q)) {label.put(q,(byte)2);front.add(q);}
                        beyond=o;
                    }
                }
                if(beyond!=Long.MIN_VALUE) sea.add(beyond);
            }
            if(sea.isEmpty()) return new Water(null,null,null,7);
            for(long q:rim) if(!label.containsKey(q)) {label.put(q,(byte)1);front.add(q);}
            // Nearest by a path whose every step costs a little more or less by a field a few blocks across, so the line the two
            // fronts meet on wanders across the channel instead of running along a lattice row (R168).
            var cost=new HashMap<Long,Double>();var order=new PriorityQueue<long[]>((a,b)->Double.compare(cost.get(a[0]),cost.get(b[0])));
            for(long q:front) {cost.put(q,label.get(q)==2?-.01:0.0);order.add(new long[]{q});}
            var done=new HashSet<Long>();
            while(!order.isEmpty()) {
                long at=order.poll()[0];
                if(!done.add(at)) continue;
                byte lb=label.get(at);double c0=cost.get(at);
                for(int d=0;d<4;d++) {
                    long q=point(pi(at)+N4I[d],pj(at)+N4J[d]);
                    if(done.contains(q)||!inDiscs(q,mouths)||!r.wet(q)||Float.isInfinite(r.depth(q))||!r.crossing(at,q)) continue;
                    double step=1+.9*(Noise.value(model.seed^0xB10BA75L,(pi(q)*STEP+OFFSET)/6.5,0,(pj(q)*STEP+OFFSET)/6.5)+1)/2;
                    Double held=cost.get(q);
                    if(held!=null&&held<=c0+step) continue;
                    cost.put(q,c0+step);label.put(q,lb);order.add(new long[]{q});
                }
            }
            // The bay must meet the sea somewhere in a disc, through water: a pool the lattice joined to the sea across a strip of
            // ground narrower than a step has a rim of nothing, or a rim the sea's side of the disc never reaches.
            boolean meets=false;
            for(var e:label.entrySet()) {
                if(e.getValue()!=1) continue;
                long at=e.getKey();
                for(int d=0;d<4&&!meets;d++) {
                    long q=point(pi(at)+N4I[d],pj(at)+N4J[d]);
                    Byte other=label.get(q);
                    if(other!=null&&other==2&&r.crossing(at,q)) meets=true;
                }
                if(meets) break;
            }
            if(!meets) return new Water(null,null,null,7);
            for(var e:label.entrySet()) if(e.getValue()==1) bay.add(e.getKey());
            return new Water(bay,sea,mouths,-1);
        }
    }
    private static boolean inDiscs(long point,List<Mouth> mouths) {
        for(var m:mouths) if(inDisc(point,m.x(),m.z(),m.radius()*m.radius())) return true;
        return false;
    }
    private static boolean inDisc(long point,double x,double z,double r2) {
        double dx=pi(point)*STEP+OFFSET-x,dz=pj(point)*STEP+OFFSET-z;
        return dx*dx+dz*dz<=r2;
    }

    /** Reasons a pool was turned down, for the census. */
    static final String[] REASONS={"a channel, not a basin","too small","too large","too deep","too shallow","cold water",
            "exposed coast","joined to no open sea","another way out","found twice or inside a bay","a river's channel","closed on the lattice","a delta's water"};
    private final int[] rejected=new int[REASONS.length];
    /** With -DbioBays.debug=true every candidate the search measures and turns down is printed, with its mouth, its measures
     *  as far as they were taken, and why: what the census's reasons were calibrated from. */
    static final boolean DEBUG=Boolean.getBoolean("bioBays.debug");
    private static final ThreadLocal<String> CONTEXT=new ThreadLocal<>();
    private void reject(int reason) {
        if(DEBUG&&CONTEXT.get()!=null) System.out.println("    candidate "+CONTEXT.get()+": "+REASONS[reason]);
        synchronized(rejected) {rejected[reason]++;}
    }

    /** A candidate bay: the pools sharing one mouth, on the lattice that found them. */
    private record Candidate(Lattice lattice,int saddle,List<Pool> pools) {}

    private List<Bay> search(Cluster c) {
        long start=System.nanoTime();
        var candidates=new LinkedHashMap<Long,Candidate>();
        int step=coarseStep;
        int ox=Math.floorDiv(c.minX-OFFSET,step)*step+OFFSET-step,oz=Math.floorDiv(c.minZ-OFFSET,step)*step+OFFSET-step;
        int ni=(c.maxX-ox)/step+2,nj=(c.maxZ-oz)/step+2;
        var reader=new Reader(c);
        var coarse=new Lattice(reader,ox,oz,step,ni,nj);
        if(step==STEP) {
            for(var p:pools(coarse,MOUTH_MAX,ENCLOSURE,WIDEST_MIN,0)) add(candidates,coarse,p);
        } else {
            // The coarse lattice resolves no mouth narrower than its step, so it is read generously: any pool a little wider
            // than its channel, and any water that met no open water, whose mouth may be narrower than a step.
            record Window(Lattice lattice,List<Pool> pools) {}
            var searched=new ArrayList<Window>();
            for(var p:pools(coarse,MOUTH_MAX*1.5+2*step,1.6,WIDEST_MIN,AREA_MIN)) {
                // Water that met no open water on the coarse lattice may still have a mouth narrower than a step, but most such
                // water is a hollow flooded behind the shore: a short walk toward open sea tells the two apart before a window is
                // read round it.
                if(p.closed()&&!reader.open(pointAt(coarse.bx(p.peak()),coarse.bz(p.peak())),CLOSED_REACH)) {reject(11);continue;}
                int[] box=box(coarse,p);
                if(box==null||(double)(box[2]-box[0])*(box[3]-box[1])>AREA_MAX*3) continue;
                int margin=2*step+32;
                int fx=Math.floorDiv(box[0]-margin-OFFSET,STEP)*STEP+OFFSET,fz=Math.floorDiv(box[1]-margin-OFFSET,STEP)*STEP+OFFSET;
                int fi=(box[2]+margin-fx)/STEP+1,fj=(box[3]+margin-fz)/STEP+1;
                // A window already read that holds this one is read again for nothing.
                Window window=null;
                for(var w:searched) if(w.lattice().ox<=fx&&w.lattice().oz<=fz&&w.lattice().ox+(w.lattice().ni-1)*STEP>=fx+(fi-1)*STEP
                        &&w.lattice().oz+(w.lattice().nj-1)*STEP>=fz+(fj-1)*STEP) {window=w;break;}
                if(window==null) {
                    var lattice=new Lattice(reader,fx,fz,STEP,fi,fj);
                    window=new Window(lattice,pools(lattice,MOUTH_MAX,ENCLOSURE,WIDEST_MIN,0));
                    searched.add(window);
                }
                var fine=window.lattice();
                for(var f:window.pools()) {
                    int px=fine.bx(f.peak()),pz=fine.bz(f.peak());
                    if(px>=box[0]-step&&px<=box[2]+step&&pz>=box[1]-step&&pz<=box[3]+step) add(candidates,fine,f);
                }
            }
        }
        // Every candidate measured, then kept largest first, so a pool nested in a bay that qualifies is part of that bay, and
        // one nested in water that does not may be a bay of its own.
        var measured=new ArrayList<Bay>();
        for(var cand:candidates.values()) {
            var bay=measure(c,reader,cand);
            if(bay!=null) measured.add(bay);
        }
        measured.sort(Comparator.comparingDouble((Bay b)->-b.area).thenComparingDouble(b->b.x).thenComparingDouble(b->b.z));
        var kept=new ArrayList<Bay>();
        next:
        for(var bay:measured) {
            for(var o:kept) if(o.holds(pointAt(bay.x,bay.z))||bay.holds(pointAt(o.x,o.z))||o.holds(pointAt(bay.mouthX,bay.mouthZ))) {reject(9);continue next;}
            if(bay.sea.stream().noneMatch(reader::open)) {
                reject(7);continue;
            }
            kept.add(bay);
        }
        c.seconds=(System.nanoTime()-start)/1e9;
        return kept;
    }
    private void add(Map<Long,Candidate> candidates,Lattice l,Pool p) {
        if(p.closed()) {reject(11);return;}
        long key=(long)l.bx(p.saddle())<<32^(l.bz(p.saddle())&0xFFFFFFFFL);
        var held=candidates.get(key);
        if(held==null) candidates.put(key,new Candidate(l,p.saddle(),new ArrayList<>(List.of(p))));
        else if(held.lattice()==l) held.pools().add(p);
    }

    private boolean delta(double bx,double bz) {
        var at=model.grid.facePoint(bx,bz);
        var place=model.deltas.place(at.face(),(at.u()+1)*model.grid.n*.5-.5,(at.v()+1)*model.grid.n*.5-.5);
        return place!=null&&place.presence()>.05;
    }
    /** A candidate's water and measures, or null (with its reason counted) if it is not a bay. */
    private Bay measure(Cluster c,Reader r,Candidate cand) {
        var l=cand.lattice();
        float level=cand.pools().get(0).level();
        double mouth=l.width(level);
        double mouthX=l.bx(cand.saddle()),mouthZ=l.bz(cand.saddle());
        if(DEBUG) CONTEXT.set(String.format(Locale.ROOT,"mouth %.0f,%.0f width %.0f",mouthX,mouthZ,mouth));
        int best=0,size=0;
        var peaks=new ArrayList<long[]>();
        for(int k=0;k<cand.pools().size();k++) {
            var p=cand.pools().get(k);
            peaks.add(new long[]{pointAt(l.bx(p.peak()),l.bz(p.peak()))});
            if(l.dist[p.peak()]>l.dist[cand.pools().get(best).peak()]) best=k;
            size+=p.size();
        }
        var widestPool=cand.pools().get(best);
        double widest=l.width(l.dist[widestPool.peak()]);
        int cap=(int)Math.min(AREA_MAX/(STEP*STEP)+1,6L*size*l.step*l.step/(STEP*STEP)+600);
        // A further mouth may be no wider than the first, and all of them together no wider than one a bay could have alone.
        var water=flood(r,l,peaks,new Mouth(mouthX,mouthZ,mouth),mouth,cap);
        if(water.points()==null) {reject(water.reason());return null;}
        double mouths=0;
        for(var m:water.mouths()) mouths+=m.width();
        if(mouths>MOUTH_MAX||widest<ENCLOSURE*mouths) {reject(0);return null;}
        var points=water.points();
        double area=points.size()*(double)STEP*STEP;
        if(DEBUG) CONTEXT.set(CONTEXT.get()+String.format(Locale.ROOT," area %.0f",area));
        if(area<AREA_MIN) {reject(1);return null;}
        if(area>AREA_MAX) {reject(2);return null;}
        double depth=0;int deep=0;
        int channel=0;
        for(long p:points) {float d=r.depth(p);depth+=d;if(d>DEEP) deep++;if(r.channel(p)) channel++;}
        if(channel>CHANNEL_SHARE*points.size()) {reject(10);return null;}
        // A basin, not a channel: water spread along an inlet or a straight cut has an area many times the square of its widest
        // water, where a bay's is a few (a two-to-one ellipse holds 1.6, a four-to-one 3.1).
        if(area>COMPACT*widest*widest) {reject(0);return null;}
        depth/=points.size();
        if(DEBUG) CONTEXT.set(CONTEXT.get()+String.format(Locale.ROOT," depth %.2f deep %.2f",depth,(double)deep/points.size()));
        if(depth>MEAN_DEPTH_MAX||(double)deep/points.size()>DEEP_SHARE_MAX) {reject(3);return null;}
        if(depth<MEAN_DEPTH_MIN) {reject(4);return null;}
        int px=l.bx(widestPool.peak()),pz=l.bz(widestPool.peak());
        var at=model.grid.facePoint(mouthX,mouthZ);
        // A delta's interdistributary bay is the river's: its distributaries flush it with fresh water every day.
        if(delta(px,pz)||delta(mouthX,mouthZ)) {reject(12);return null;}
        double warm=Math.min(model.column(px,pz).temperature(),model.column((int)mouthX,(int)mouthZ).temperature());
        if(warm<WARM) {reject(5);return null;}
        double exposure=model.grid.interpolate(model.coasts.exposureField(),at.face(),at.u(),at.v());
        if(exposure>SHELTERED+.15) {reject(6);return null;}
        // The lattice box of the water, two points wider, marking the bay's water and every other water beside it, so a
        // column at the bay's edge finds its nearest water honestly; and the fringe of ground round the water.
        int mi=Integer.MAX_VALUE,mj=Integer.MAX_VALUE,xi=Integer.MIN_VALUE,xj=Integer.MIN_VALUE;
        for(long p:points) {mi=Math.min(mi,pi(p));mj=Math.min(mj,pj(p));xi=Math.max(xi,pi(p));xj=Math.max(xj,pj(p));}
        mi-=2;mj-=2;xi+=2;xj+=2;
        int bi=xi-mi+1,bj=xj-mj+1;byte[] cells=new byte[bi*bj];
        int ground=0,marsh=0;
        for(long p:points) {
            cells[(pj(p)-mj)*bi+pi(p)-mi]=1;
            for(int dj=-2;dj<=2;dj++) for(int di=-2;di<=2;di++) {
                long q=point(pi(p)+di,pj(p)+dj);int k=(pj(q)-mj)*bi+pi(q)-mi;
                if(cells[k]!=0||points.contains(q)) continue;
                float d=r.depth(q);
                if(!Float.isNaN(d)&&!Float.isInfinite(d)) cells[k]=2;
                else if(Math.abs(di)+Math.abs(dj)==1&&Float.isNaN(d)) {
                    ground++;
                    if(model.column(pi(q)*STEP+OFFSET,pj(q)*STEP+OFFSET).wetland()>=Wetlands.BIOME_BAR) marsh++;
                }
            }
        }
        var bay=new Bay(c.id,px,pz,mouthX,mouthZ,mouth,widest,area,depth,(double)deep/points.size(),warm,exposure,
                ground==0?0:(double)marsh/ground,mi,mj,bi,bj,cells);
        bay.sea=water.sea();bay.mouths=List.copyOf(water.mouths());
        bay.channelShare=(double)channel/points.size();
        return bay;
    }

    // ---- Lookup ----

    private List<Bay> bays(Cluster c) {
        var held=c.bays;
        if(held!=null) return held;
        synchronized(c) {
            held=c.bays;
            if(held==null) c.bays=held=List.copyOf(search(c));
        }
        return held;
    }
    /** Every bay on the planet, in cluster order, searching every cluster. For reports and the census: the game only ever
     *  searches the clusters it asks about. */
    public List<Bay> all() {
        var out=new ArrayList<Bay>();
        for(var c:clusters) out.addAll(bays(c));
        return out;
    }
    public int clusterCount() {return clusters.size();}
    public int candidateCells() {int n=0;for(var c:clusters) n+=c.cells;return n;}
    /** The longest one cluster's search took, in seconds, of those searched: what a chunk that first touches it waits. */
    public double slowestSearch() {double s=0;for(var c:clusters) if(c.bays!=null) s=Math.max(s,c.seconds);return s;}
    public String rejections() {
        var sb=new StringBuilder();
        synchronized(rejected) {for(int k=0;k<REASONS.length;k++) if(rejected[k]>0) sb.append(sb.isEmpty()?"":", ").append(rejected[k]).append(' ').append(REASONS[k]);}
        return sb.isEmpty()?"none":sb.toString();
    }

    /** The bay whose water a column's nearest lattice water is, or null: searching the column's cluster first if no one
     *  has. Cheap where no cluster is near, which is nearly everywhere. */
    public Bay bayAt(int blockX,int blockZ) {
        return bayAt(blockX,blockZ,false,0);
    }
    private Bay bayAt(int blockX,int blockZ,boolean biome,int y) {
        int[] ids=bins.get(key(Math.floorDiv(blockX,BIN),Math.floorDiv(blockZ,BIN)));
        if(ids==null) return null;
        boolean checked=false;
        for(int id:ids) {
            var cluster=clusters.get(id);
            // Don't start (or wait for) a whole lattice search for an impossible query.
            // Keep the bin-only miss and the already-searched path free of terrain reads.
            if(cluster.bays==null&&!checked) {
                if(biome) {
                    var s=model.column(blockX,blockZ);
                    if(!claimable(s,y)) return null;
                } else if(!possibleShore(blockX,blockZ)) return null;
                checked=true;
            }
            for(var b:bays(cluster)) if(b.member(blockX,blockZ)) return b;
        }
        return null;
    }
    // Oyster decoration visits a 40x40 square. The root itself may be dry, so rule out
    // only chunks without ANY possible sea point in Bay.member's jittered neighbourhood.
    // Immutable negative entries are per planet. A collision just repeats the check.
    private record Dry(int x,int z) {}
    private final Dry[] dry=new Dry[64];
    private boolean possibleShore(int x,int z) {
        int x0=x&~15,z0=z&~15,slot=((x>>4)&7)|(((z>>4)&7)<<3);
        Dry known=dry[slot];
        if(known!=null&&known.x()==x0&&known.z()==z0) return false;
        // member uses floor(lattice coordinate) plus -1..2, at most two steps
        // either way. Include river channels as Reader.raw does for crossings.
        int pad=2*STEP+(int)Math.ceil(JITTER);
        int firstX=Math.floorDiv(x0-pad-OFFSET+STEP-1,STEP)*STEP+OFFSET;
        int firstZ=Math.floorDiv(z0-pad-OFFSET+STEP-1,STEP)*STEP+OFFSET;
        for(int bz=firstZ;bz<=z0+15+pad;bz+=STEP) for(int bx=firstX;bx<=x0+15+pad;bx+=STEP) {
            var s=model.column(bx,bz);
            if(s.height()<sea&&Double.isFinite(s.water())&&s.water()<=sea+.01) return true;
        }
        dry[slot]=new Dry(x0,z0);
        return false;
    }
    /** Whether a column is bay water: sea water, and the bay's. */
    public boolean water(PlanetModel.Sample s,int blockX,int blockZ) {
        return water(s,sea)&&bayAt(blockX,blockZ)!=null;
    }
    /** The biome source's claim at a quart whose north-west-bottom block is (4x, 4y, 4z), read at its centre column: the bay's
     *  water ({@link #claims}), less the block of water among a mangrove's roots the wetland keeps as its fringe, and less a
     *  blue hole's shaft or a sabkha's flooded edge where the source has those, which keep their own claims. The bay is looked
     *  for first in the bins, so everywhere but a bay's clusters costs at most one lookup and no column. */
    public boolean claimsQuart(int x,int y,int z,boolean blueHoles,boolean sabkha) {
        int cx=x*4+2,cz=z*4+2,cy=y*4+2;
        if(cy>sea+24||bayAt(cx,cz,true,cy)==null) return false;
        var c=model.column(cx,cz);
        if(!claimable(c,cy)) return false;
        if(c.wetland()>=Wetlands.BIOME_BAR&&sea-c.height()<FRINGE) return false;
        if(blueHoles&&BlueHoles.of(model).claims(cx,y*4+2,cz)) return false;
        return !sabkha||!SubBiomes.sabkha(model,c,cx,cz);
    }
    /** The biome claim at a block (a quart's centre): the bay's water from just under its bed to the air over it. */
    public boolean claims(PlanetModel.Sample s,int blockX,int y,int blockZ) {
        return claimable(s,y)&&bayAt(blockX,blockZ)!=null;
    }
    private boolean claimable(PlanetModel.Sample s,int y) {
        return y>=s.height()-8&&y<=sea+24&&water(s,sea);
    }
    /** R212. Whether a column is a bay's shore for its oysters: its nearest water on the lattice is a bay's, which holds for the
     *  bay's own water, for the block of water among a mangrove's roots at its edge that the wetland keeps, and for the ground a
     *  few blocks behind them. The decoration lays oysters only on a root or trunk in water there; this says only which bay. */
    public boolean oysterShore(int blockX,int blockZ) {return bayAt(blockX,blockZ)!=null;}
    /** R212. Water a red mangrove stands in: the sea's water under a mangrove wetland (the biome source's rule, {@link
     *  Ecoregions#at}: a wetland at or over its biome bar, warm enough that mangrove is the larger share), shallower than
     *  {@link #FRINGE}, which is the water among the roots the wetland keeps and its trees stand in; deeper, the bay claims it
     *  and no tree grows. */
    public static boolean mangroveWater(PlanetModel.Sample s,int sea) {
        return water(s,sea)&&sea-s.height()<FRINGE&&s.wetland()>=Wetlands.BIOME_BAR&&Wetlands.mangroveShare(s.temperature())>=.5;
    }
    private static long key(int bx,int bz) {return (long)bx<<32^(bz&0xFFFFFFFFL);}
}
