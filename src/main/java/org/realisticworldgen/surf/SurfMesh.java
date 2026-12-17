package org.realisticworldgen.surf;

/** R379. Turns the fields and the clock into quads, and nothing else.
 *
 *  Horizontal quads a fraction above the water's own surface (or the ground, where the swash runs), shaded at their
 *  corners. The corners are shared with the neighbouring quads -- the same world point at the same moment gives the same
 *  colour -- so the sheet reads as one surface rather than as a grid of tiles, and everything that overlaps (five
 *  trains, the breaker, the foam it left, the light off the surface) is composited at the corner rather than by drawing
 *  one translucent sheet over another, which no depth buffer sorts.
 *
 *  THE QUADS GROW WITH DISTANCE -- one block near the eye, then two, four and eight -- because a wave at a hundred and
 *  fifty blocks is a few pixels tall. Three things keep the bands from showing, and each was a fault first:
 *  - WHAT is drawn is filtered by the distance itself, continuously, and not by which band a point is in
 *    ({@link SurfLook#keep}); so both sides of a band edge draw the same thing and the edge has nothing to show.
 *  - A big quad is only laid where the water under it is ONE sheet at ONE height. Where it would cross a shoreline or
 *    a step of a river it is broken into single blocks, because a four-block quad laid at the height of the water in
 *    its middle stands in the air over a beach, and one laid at the beach's height floats over the sea -- a pale tile
 *    hanging over the water that jumps as the band moves with the eye.
 *  - The light is taken PER VERTEX from the air over the water round that corner, averaged the way the game's smooth
 *    lighting averages it. It used to be one value per quad, from whichever block the quad's corner fell in; on a big
 *    quad that block was often the beach, which is solid, which has no light, and the quad came out black. Under a
 *    tree or a cliff every quad was one flat shade with a step to the next: those were the glitching shadows.
 *
 *  What it costs is bounded by three things, in this order: whole tiles with nothing in them are never visited; a quad
 *  whose four corners are all clear is never emitted; and the step grows with distance. Past the wave distance the
 *  sheet has faded to nothing and nothing is walked at all.
 *
 *  It knows nothing about Minecraft, so the same walk feeds the game's renderer and the offline preview, and what is
 *  looked at in a picture is the geometry that is drawn. */
public final class SurfMesh {
    private SurfMesh() {}
    /** Tiles the walk is done in. Sixteen, so it lines up with a chunk and a whole tile can be dismissed at once. */
    public static final int TILE=16;
    /** Where the quad step doubles, in blocks from the eye. */
    public static final float NEAR=36,MID=76,OUTER=152;
    /** The sample spacing the filter assumes at a distance: never finer than the quads actually are there. */
    public static float spacing(float distance) {return Math.max(1,distance/18F);}

    /** How many authored foam tiles are stacked in the texture, and which of them a block gets. Kept here rather
     *  than in the renderer so that the offline preview lays the same tile on the same block and what is looked at in
     *  a picture is what would be drawn in the game. */
    public static final int VARIANTS=4;
    public static int variant(int x,int z) {return Math.floorMod(x*7+z*13,VARIANTS);}
    /** One of the eight ways a square tile can be laid down: flip u, flip v, swap the two. */
    public static int turn(int x,int z) {return Math.floorMod(x*31+z*17,8);}
    public static float turnedU(int turn,float u,float v) {float a=(turn&4)!=0?v:u;return (turn&1)!=0?1-a:a;}
    public static float turnedV(int turn,float u,float v) {float b=(turn&4)!=0?u:v;return (turn&2)!=0?1-b:b;}

    public interface Sink {
        /** One horizontal quad at height {@code y}, corners (x0,z0),(x1,z0),(x1,z1),(x0,z1), each a packed ARGB. */
        void quad(float x0,float z0,float x1,float z1,float y,int c00,int c10,int c11,int c01);
        /** The same with the light at each corner: {@code sky << 8 | block}, each 0 to 240 in sixteenths of a level,
         *  smooth, as {@link SurfMesh#light} gives it. */
        default void quad(float x0,float z0,float x1,float z1,float y,int c00,int c10,int c11,int c01,
                          int l00,int l10,int l11,int l01) {quad(x0,z0,x1,z1,y,c00,c10,c11,c01);}
        /** One VERTICAL quad standing on a block face: the foot of it runs from (x0,z0) to (x1,z1) at height y0, the
         *  head of it at y1. Corners are given foot first, in the order (x0,y0),(x1,y0),(x1,y1),(x0,y1). */
        void wall(float x0,float z0,float x1,float z1,float y0,float y1,int c00,int c10,int c11,int c01);
        /** The same with the light of the water at its foot. */
        default void wall(float x0,float z0,float x1,float z1,float y0,float y1,int c00,int c10,int c11,int c01,int light) {
            wall(x0,z0,x1,z1,y0,y1,c00,c10,c11,c01);
        }
    }
    /** Asked once per tile, before any of its cells are shaded. The frustum goes here rather than at the quad: a
     *  tile behind the eye costs one test instead of two hundred and fifty-six, and shading is the expensive half. */
    public interface Tiles {
        boolean visible(float x0,float z0,float x1,float z1);
    }

    /** Walks everything within the view's wave distance and hands the sink every quad that has anything on it.
     *  {@code far} may be null, and then only the coast field is drawn. */
    public static void water(SurfField f,SurfFar far,SurfView v,Tiles tiles,Sink sink) {water(f,far,v,-1,tiles,sink);}
    /** The same, with the step forced rather than taken from the distance: the plan view of the preview wants one
     *  step over the whole field, so that what it shows is the shape of the wave and not the shape of the lattice. */
    public static void water(SurfField f,SurfFar far,SurfView v,int forcedStep,Tiles tiles,Sink sink) {
        water(f,far,null,null,1,v,forcedStep,tiles,sink);
    }
    /** The same while an old build is being faded out: the quads are the new build's, and each corner's colour is the
     *  old one's and the new one's mixed by {@code fade}, so a rebuild never shows as a jump. */
    public static void water(SurfField f,SurfFar far,SurfField was,SurfFar wasFar,float fade,SurfView v,int forcedStep,
                             Tiles tiles,Sink sink) {
        if(f==null) return;
        float radius=v.fadeTo;
        double eyeX=v.eyeX,eyeZ=v.eyeZ;
        int loX=far!=null?far.originX:f.originX,loZ=far!=null?far.originZ:f.originZ;
        int hiX=loX+(far!=null?far.size:f.size)-1,hiZ=loZ+(far!=null?far.size:f.size)-1;
        int minX=Math.max(loX,(int)Math.floor(eyeX-radius)),maxX=Math.min(hiX,(int)Math.ceil(eyeX+radius));
        int minZ=Math.max(loZ,(int)Math.floor(eyeZ-radius)),maxZ=Math.min(hiZ,(int)Math.ceil(eyeZ+radius));
        // The tiles to draw: near enough, with something on them, and in view.
        var probe=new Walk(f,far,v,sink);
        int[] list=new int[64];int count=0;
        for(int tz=Math.floorDiv(minZ,TILE)*TILE;tz<=maxZ;tz+=TILE)
            for(int tx=Math.floorDiv(minX,TILE)*TILE;tx<=maxX;tx+=TILE) {
                double dx=Math.max(0,Math.max(tx-eyeX,eyeX-(tx+TILE))),dz=Math.max(0,Math.max(tz-eyeZ,eyeZ-(tz+TILE)));
                double near=Math.sqrt(dx*dx+dz*dz);
                if(near>radius) continue;
                if(!probe.lively(tx,tz)) continue;
                if(tiles!=null&&!tiles.visible(tx,tz,tx+TILE,tz+TILE)) continue;
                int step=forcedStep>0?forcedStep:near<NEAR?1:near<MID?2:near<OUTER?4:8;
                if(count+3>list.length) list=java.util.Arrays.copyOf(list,list.length*2);
                list[count++]=tx;list[count++]=tz;list[count++]=step;
            }
        int n=count/3;
        float wasFade=was!=null&&fade<1?Math.max(0,fade):1;
        if(!parallel||n<8||workers()<2) {
            if(wasFade<1) {probe.was=was;probe.wasFar=wasFar;probe.fade=wasFade;}
            for(int k=0;k<n;k++) probe.tile(list[k*3],list[k*3+1],list[k*3+2],forcedStep);
            return;
        }
        // SHADED IN PARALLEL, DRAWN IN ORDER. Every corner of every tile is independent of every other, so the tiles
        // are shaded on a few worker threads into buffers of their own and then handed to the sink one after
        // another on the calling thread, which is the only one allowed to write into the frame.
        Recorder[] out=recorders(n);
        int workers=Math.min(workers(),n/4+1);
        var jobs=new java.util.ArrayList<java.util.concurrent.Callable<Void>>(workers);
        final int[] all=list;
        for(int w=0;w<workers;w++) {
            final int first=w;
            jobs.add(()->{
                var walk=new Walk(f,far,v,null);
                if(wasFade<1) {walk.was=was;walk.wasFar=wasFar;walk.fade=wasFade;}
                for(int k=first;k<n;k+=workers) {
                    walk.sink=out[k].reset();
                    walk.tile(all[k*3],all[k*3+1],all[k*3+2],forcedStep);
                }
                return null;
            });
        }
        try {
            for(var done:pool().invokeAll(jobs)) done.get();
        } catch(java.util.concurrent.ExecutionException e) {throw new RuntimeException(e.getCause());
        } catch(InterruptedException e) {Thread.currentThread().interrupt();return;}
        for(int k=0;k<n;k++) out[k].replay(sink);
    }

    /** Whether the walk shades its tiles on worker threads. The preview turns it off to measure one thread's cost. */
    public static volatile boolean parallel=true;
    private static java.util.concurrent.ForkJoinPool pool;
    private static int workers;
    /** A few threads, never most of the machine: the game has its own work to do on the rest. */
    static int workers() {
        if(workers==0) workers=Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()/2));
        return workers;
    }
    private static synchronized java.util.concurrent.ForkJoinPool pool() {
        if(pool==null) pool=new java.util.concurrent.ForkJoinPool(workers(),p->{
            var t=java.util.concurrent.ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(p);
            t.setName("realistic-worldgen-surf-shade-"+t.getPoolIndex());t.setDaemon(true);return t;},null,false);
        return pool;
    }
    private static Recorder[] kept=new Recorder[0];
    private static synchronized Recorder[] recorders(int n) {
        if(kept.length<n) {
            var more=java.util.Arrays.copyOf(kept,Math.max(n,kept.length*2));
            for(int i=kept.length;i<more.length;i++) more[i]=new Recorder();
            kept=more;
        }
        return kept;
    }

    /** One tile's quads, kept until they can be handed over in order. Floats are kept as their bits. */
    private static final class Recorder implements Sink {
        int[] data=new int[1024];int size;
        Recorder reset() {size=0;return this;}
        private void room(int k) {if(size+k>data.length) data=java.util.Arrays.copyOf(data,Math.max(size+k,data.length*2));}
        private void put(float v) {data[size++]=Float.floatToRawIntBits(v);}
        @Override public void quad(float x0,float z0,float x1,float z1,float y,int c00,int c10,int c11,int c01) {
            quad(x0,z0,x1,z1,y,c00,c10,c11,c01,240<<8,240<<8,240<<8,240<<8);
        }
        @Override public void quad(float x0,float z0,float x1,float z1,float y,int c00,int c10,int c11,int c01,
                                   int l00,int l10,int l11,int l01) {
            room(14);
            data[size++]=0;put(x0);put(z0);put(x1);put(z1);put(y);
            data[size++]=c00;data[size++]=c10;data[size++]=c11;data[size++]=c01;
            data[size++]=l00;data[size++]=l10;data[size++]=l11;data[size++]=l01;
        }
        @Override public void wall(float x0,float z0,float x1,float z1,float y0,float y1,int c00,int c10,int c11,int c01) {
            wall(x0,z0,x1,z1,y0,y1,c00,c10,c11,c01,240<<8);
        }
        @Override public void wall(float x0,float z0,float x1,float z1,float y0,float y1,int c00,int c10,int c11,int c01,int light) {
            room(12);
            data[size++]=1;put(x0);put(z0);put(x1);put(z1);put(y0);put(y1);
            data[size++]=c00;data[size++]=c10;data[size++]=c11;data[size++]=c01;data[size++]=light;
        }
        void replay(Sink sink) {
            int[] d=data;
            for(int i=0;i<size;) {
                if(d[i]==0) {
                    sink.quad(f(d[i+1]),f(d[i+2]),f(d[i+3]),f(d[i+4]),f(d[i+5]),d[i+6],d[i+7],d[i+8],d[i+9],
                            d[i+10],d[i+11],d[i+12],d[i+13]);
                    i+=14;
                } else {
                    sink.wall(f(d[i+1]),f(d[i+2]),f(d[i+3]),f(d[i+4]),f(d[i+5]),f(d[i+6]),d[i+7],d[i+8],d[i+9],d[i+10],d[i+11]);
                    i+=12;
                }
            }
        }
        private static float f(int bits) {return Float.intBitsToFloat(bits);}
    }

    /** The light at a vertex: the air over the water (or ground) of the up-to-four columns round this corner,
     *  averaged, leaving out any that cannot be read. As the game's smooth lighting does it, so a shadow's edge is a
     *  ramp across a block and not a step at a quad. {@code sky << 8 | block}, each in sixteenths of a level. */
    public static int light(SurfField f,SurfFar far,int x,int z) {
        int sky=0,block=0,found=0;
        for(int k=0;k<4;k++) {
            int bx=x-(k&1),bz=z-(k>>1);
            int l;
            if(far!=null&&far.holds(bx,bz)) l=far.light[far.index(bx,bz)];
            else if(f.holds(bx,bz)) l=f.light[f.index(bx,bz)];
            else continue;
            if(l<0) continue;
            sky+=l>>4&15;block+=l&15;found++;
        }
        if(found==0) return 240<<8;
        return Math.round(sky*16F/found)<<8|Math.round(block*16F/found);
    }

    /** One walk's state: the fields, the frame, and the scratch it shades into. */
    private static final class Walk {
        final SurfField f;final SurfFar far;final SurfView v;Sink sink;
        final SurfLook.Spot spot=new SurfLook.Spot();
        final int[] shade=new int[(TILE+1)*(TILE+1)],fine=new int[(TILE+1)*(TILE+1)];
        final int n;
        /** The build being faded out, and how far the new one has faded in. */
        SurfField was;SurfFar wasFar;float fade=1;
        final float ex,ez;
        Walk(SurfField f,SurfFar far,SurfView v,Sink sink) {
            this.f=f;this.far=far;this.v=v;this.sink=sink;n=f.cells();ex=(float)v.eyeX;ez=(float)v.eyeZ;
        }

        /** The light at each corner of the tile being drawn, worked out once each: a corner is shared by up to four
         *  quads, and each asks. */
        final int[] lights=new int[(TILE+1)*(TILE+1)];
        int lightX=Integer.MIN_VALUE,lightZ;
        int light(int x,int z) {
            int a=x-lightX,b=z-lightZ;
            if(a<0||b<0||a>TILE||b>TILE) return SurfMesh.light(f,far,x,z);
            int k=b*(TILE+1)+a,l=lights[k];
            if(l==-1) lights[k]=l=SurfMesh.light(f,far,x,z);
            return l;
        }

        int colour(float x,float z,int forced) {
            float dx=x-ex,dz=z-ez,d=(float)Math.sqrt(dx*dx+dz*dz);
            float spacing=forced>0?forced:spacing(d);
            int c=SurfLook.surf(f,far,spot,v,x-.5F,z-.5F,spacing,d);
            if(was==null) return c;
            return SurfLook.mix(SurfLook.surf(was,wasFar,spot,v,x-.5F,z-.5F,spacing,d),c,fade);
        }

        /** True when any part of the tile could show anything. Reading the cells straight is cheaper than any summary
         *  that would then have to be kept up to date. */
        boolean lively(int tx,int tz) {
            for(int z=tz;z<tz+TILE;z+=2) for(int x=tx;x<tx+TILE;x+=2) {
                if(nearCell(x,z)) {
                    int i=f.index(x,z);
                    byte fl=f.flags[i];
                    if((fl&(SurfField.UNLOADED|SurfField.COVERED))!=0) continue;
                    if((fl&SurfField.WATER)==0&&f.shore[i]<-SurfLook.SWASH) continue;
                    if(f.broken[i]>.01F||f.slack[i]>.05F||f.rock[i]>.05F) return true;
                    for(int t=0;t<SurfField.TRAINS;t++) if(f.height[t*n+i]>.004F||f.breaking[t*n+i]>.02F) return true;
                } else if(far!=null&&far.holds(x,z)&&far.open(far.index(x,z))) return true;
            }
            return false;
        }
        /** Whether a block is drawn from the coast field: inside it and inside the margin its values are trusted in. */
        boolean nearCell(int x,int z) {
            if(!f.holds(x,z)) return false;
            if(far==null) return true;
            float inner=Math.min(Math.min(x-f.originX,f.originX+f.size-x),Math.min(z-f.originZ,f.originZ+f.size-z));
            return inner>=SurfLook.EDGE;
        }
        /** Height of the sheet over a block, or NaN where nothing is drawn: water open to the sky carries it at the
         *  surface; ground near enough the sea for a swash carries it on the ground; nothing else does. */
        float top(int x,int z) {
            if(f.holds(x,z)) {
                int i=f.index(x,z);
                byte fl=f.flags[i];
                if((fl&(SurfField.COVERED|SurfField.UNLOADED))!=0) return Float.NaN;
                if((fl&SurfField.WATER)!=0) return f.surface[i];
                // The wet sheet lies on the GROUND, not on the water: a swash drawn at sea level would be a pane of
                // glass standing in the air over the beach it is supposed to be running up.
                return f.shore[i]<-SurfLook.SWASH||!nearCell(x,z)?Float.NaN:f.ground[i];
            }
            if(far!=null&&far.holds(x,z)) {int i=far.index(x,z);return far.open(i)?far.surface[i]:Float.NaN;}
            return Float.NaN;
        }
        boolean water(int x,int z) {
            if(f.holds(x,z)) return (f.flags[f.index(x,z)]&SurfField.WATER)!=0;
            return far!=null&&far.holds(x,z)&&far.open(far.index(x,z));
        }

        void tile(int tx,int tz,int step,int forced) {
            int side=TILE/step,pitch=side+1;
            lightX=tx;lightZ=tz;
            java.util.Arrays.fill(lights,-1);
            for(int j=0;j<=side;j++) for(int i=0;i<=side;i++)
                shade[j*pitch+i]=colour(tx+i*step,tz+j*step,forced);
            for(int j=0;j<side;j++) for(int i=0;i<side;i++) {
                int c00=shade[j*pitch+i],c10=shade[j*pitch+i+1],c11=shade[(j+1)*pitch+i+1],c01=shade[(j+1)*pitch+i];
                if(((c00|c10|c11|c01)&0xFF000000)==0) continue;
                int x=tx+i*step,z=tz+j*step;
                if(step==1) {block(x,z,c00,c10,c11,c01);continue;}
                float y=uniform(x,z,step);
                if(!Float.isNaN(y)) {
                    sink.quad(x,z,x+step,z+step,y+SurfField.LIFT,c00,c10,c11,c01,
                            light(x,z),light(x+step,z),light(x+step,z+step),light(x,z+step));
                    continue;
                }
                // Not one sheet: broken into single blocks, each at its own height. The colour inside is the big
                // quad's own, interpolated from its four corners, which is what the eye would have seen of it anyway
                // at this distance; only the geometry needed breaking up.
                int p=step+1;
                float inv=1F/step;
                for(int b=0;b<=step;b++) for(int a=0;a<=step;a++)
                    fine[b*p+a]=SurfLook.bilinear(c00,c10,c11,c01,a*inv,b*inv);
                for(int b=0;b<step;b++) for(int a=0;a<step;a++)
                    block(x+a,z+b,fine[b*p+a],fine[b*p+a+1],fine[(b+1)*p+a+1],fine[(b+1)*p+a]);
            }
        }
        /** The height of a step-sized cell of water when all of it is one sheet: every block water open to the sky and
         *  every surface the same. NaN when it is not, and then it is drawn block by block. */
        float uniform(int x,int z,int step) {
            float y=Float.NaN;
            for(int b=0;b<step;b++) for(int a=0;a<step;a++) {
                int bx=x+a,bz=z+b;
                if(!water(bx,bz)) return Float.NaN;
                float t=top(bx,bz);
                if(Float.isNaN(t)) return Float.NaN;
                if(Float.isNaN(y)) y=t; else if(Math.abs(t-y)>.05F) return Float.NaN;
            }
            return y;
        }
        /** One block's quad, at its own height, and the wash up any face beside it. */
        void block(int x,int z,int c00,int c10,int c11,int c01) {
            if(((c00|c10|c11|c01)&0xFF000000)==0) return;
            float y=top(x,z);
            if(Float.isNaN(y)) return;
            sink.quad(x,z,x+1,z+1,y+SurfField.LIFT,c00,c10,c11,c01,light(x,z),light(x+1,z),light(x+1,z+1),light(x,z+1));
            if(!water(x,z)&&f.holds(x,z)&&nearCell(x,z)) walls(x,z,f.index(x,z));
        }

        /** The wash up the face of anything standing out of the water: a cliff, a boulder, the cut bank of a spit.
         *  Only at the near step, and only where there is a face to draw on -- a block whose top is under the water
         *  beside it has none, and a face a player cannot see from the water side is not worth one either. */
        void walls(int x,int z,int mid) {
            for(int e=0;e<4;e++) {
                int nx=x+(e==0?1:e==1?-1:0),nz=z+(e==2?1:e==3?-1:0);
                if(!f.holds(nx,nz)) continue;
                int j=f.index(nx,nz);
                if((f.flags[j]&SurfField.WATER)==0||(f.flags[j]&SurfField.COVERED)!=0) continue;
                float foot=f.surface[j],head=Math.min(f.ground[mid],foot+SurfLook.WALL);
                if(head-foot<.45F) continue;
                float ax=e==0?x+1:x,az=e==2?z+1:z,bx=e<2?ax:x+1,bz=e<2?z+1:az;
                // Read the wave at the WATER beside the face, at BOTH ENDS of it and at both heights. Reading it once in
                // the middle made every block of cliff one flat colour with a hard join to the next; reading it at the
                // ends means two walls meeting at a corner agree there, and a long face reads as one wet wall.
                float ox=(nx-x)*.5F,oz=(nz-z)*.5F,top=head-foot;
                float sax=ax-.5F+ox,saz=az-.5F+oz,sbx=bx-.5F+ox,sbz=bz-.5F+oz;
                // Which way this face looks, out of the rock and into the water. A sea does not care -- a wave arrives
                // from wherever it arrives -- but a river hits one side of a boulder and runs away from the other.
                float outX=nx-x,outZ=nz-z;
                int c00=SurfLook.cliff(f,sax,saz,v,0,outX,outZ),c10=SurfLook.cliff(f,sbx,sbz,v,0,outX,outZ);
                int c01=SurfLook.cliff(f,sax,saz,v,top,outX,outZ),c11=SurfLook.cliff(f,sbx,sbz,v,top,outX,outZ);
                if(((c00|c10|c01|c11)&0xFF000000)==0) continue;
                int l=f.light[j];
                int packed=l<0?240<<8:(l>>4&15)*16<<8|(l&15)*16;
                sink.wall(ax,az,bx,bz,foot+SurfField.LIFT,head,c00,c10,c11,c01,packed);
            }
        }
    }
}
