package org.realisticworldgen.surf;

import static org.realisticworldgen.surf.SurfField.TRAINS;
import static org.realisticworldgen.surf.SurfField.WIND0;

public final class SurfLook {
    private SurfLook() {}

    /** One point's bilinear weights, worked out once and used for every field read at that point, and the sums the
     *  trains add into at that point. One of these is kept by the mesh walk and reused; never shared across threads. */
    public static final class Spot {
        int i00,i10,i01,i11;
        float w00,w10,w01,w11,tx,tz;
        boolean inside;
        /** What the river layer added to the sheen at this point; written by {@link #rapid} and read once after it. */
        float riverLift;
        /** The gradient of the last {@link #readGrad}, per block. */
        float gx,gz;
        final float[] h=new float[TRAINS];
        /** The resolved slope of the sea, the slope variance of the bands too fine to draw here, and the wind sea's
         *  carrier: the sums of a cos, a sin and a over its bands, and which of them leads. */
        float sx,sz,rough,wc,ws,wa,ck,kk,domH,domK,domAlong;
        long domKey;
        /** Points the spot at a cell coordinate. Returns false outside the field. */
        public boolean at(SurfField f,float cx,float cz) {
            float fx=cx-f.originX,fz=cz-f.originZ;
            if(fx<0||fz<0||fx>f.size-1||fz>f.size-1) return inside=false;
            int x0=(int)fx,z0=(int)fz,x1=Math.min(f.size-1,x0+1),z1=Math.min(f.size-1,z0+1);
            tx=fx-x0;tz=fz-z0;
            i00=z0*f.size+x0;i10=z0*f.size+x1;i01=z1*f.size+x0;i11=z1*f.size+x1;
            w00=(1-tx)*(1-tz);w10=tx*(1-tz);w01=(1-tx)*tz;w11=tx*tz;
            return inside=true;
        }
        float read(float[] a) {return a[i00]*w00+a[i10]*w10+a[i01]*w01+a[i11]*w11;}
        float read(float[] a,int o) {return a[o+i00]*w00+a[o+i10]*w10+a[o+i01]*w01+a[o+i11]*w11;}
        /** A bilinear read and its gradient, from the same four corners. */
        float readGrad(float[] a,int o) {
            float a00=a[o+i00],a10=a[o+i10],a01=a[o+i01],a11=a[o+i11];
            gx=(a10-a00)*(1-tz)+(a11-a01)*tz;
            gz=(a01-a00)*(1-tx)+(a11-a10)*tx;
            return a00*w00+a10*w10+a01*w01+a11*w11;
        }
        /** The warp at this point, in blocks. */
        float wx,wz;
        void begin(float x,float z) {
            sx=sz=rough=wc=ws=wa=ck=kk=domH=domK=domAlong=0;domKey=0;
            wx=WARP*SurfNoise.value(SEED+501,x/WARP_SCALE,z/WARP_SCALE);
            wz=WARP*SurfNoise.value(SEED+502,x/WARP_SCALE,z/WARP_SCALE);
        }
        /** One train at this point: height, wrapped phase, the whole phase (for which crest it is), local wavenumber
         *  vector, and the direction it came from. */
        void wave(int t,float height,float th,float ph,long turns,float kx,float kz,float k,float spacing,
                  float x,float z,float dirX,float dirZ,boolean caps) {
            float a=height*.5F;
            float keep=keep(TAU/Math.max(k,1e-4F),spacing);
            // How steep the wave LOOKS, which is not quite how tall it is. This world's periods are shorter than real
            // ones so that a beach holds several crests, and its heights are real ones so that a surf zone is as wide
            // as a real one; a wave that is both is three times steeper than any sea, and drawn at that slope a storm
            // came out as a chequerboard of facets. So the slope a band shows is capped at the steepness a real sea
            // actually carries, and its height still decides where it breaks.
            float slope=Math.min(a*k,SLOPE);
            if(keep>0) {
                // The slope of a cos th wave is -a sin th times the gradient of th.
                float s=SurfWaves.sin(th)*slope*keep/Math.max(k,1e-4F);
                sx-=s*kx;sz-=s*kz;
            }
            rough+=(1-keep)*slope*slope*.5F;
            if(t>=WIND0&&caps) {
                float c=SurfWaves.cos(th),s=SurfWaves.sin(th);
                wc+=a*c;ws+=a*s;wa+=a;
                // Each band's slope on its own crest, as it really is: the steepness that breaks is the real one.
                float ak=a*k;
                ck+=ak*c;kk+=ak;
                if(height>domH) {
                    domH=height;domK=k;
                    long id=Math.round(ph/TAU)-turns;
                    domKey=SEED+id*0x9E3779B97F4A7C15L+t*7919L+101;
                    domAlong=x*-dirZ+z*dirX;
                }
            }
        }
    }
    static final float TAU=(float)(2*Math.PI);
    /** One seed for all of it. The surf is the same at the same place at the same moment on every client. */
    static final long SEED=0x5FA1C0A57L;
    /** Deep-water wavenumber of each train. */
    static final float[] DEEP_K=new float[TRAINS];
    static {for(int t=0;t<TRAINS;t++) DEEP_K[t]=SurfWaves.wavenumber(SurfField.PERIOD[t],1e4F);}

    /** The wind, metres a second, below which no wave breaks white of its own accord: about Beaufort 3. */
    static final float CAP_WIND=4F;
    /** How far inland the surf is drawn at all, in blocks. Nothing past this is ever wet. */
    public static final float SWASH=26;

    public static final float EDGE=8,HANDOVER=20;
    /** How far, in blocks, the crests are bent off straight, and over how long a stretch. A plane wave is a ruled line
     *  across the whole sea; five of them crossing still read as a woven texture, one direction under another. Real
     *  crests wander. So every train's phase is read at a point displaced by a slow field, the same for every train:
     *  a short wave, whose phase turns fast, is bent a lot and breaks into short crests; the long swell, whose phase
     *  hardly turns over a few blocks, is barely bent and stays a long line. It is fixed in the world, so a crest
     *  changes shape as it runs through it and no two crests at one place are drawn from the same moment. */
    static final float WARP=4.5F,WARP_SCALE=44F;
    /** Each train reads the warp turned through its own angle. Displaced all alike, the trains would keep their
     *  relative phases and the places where their crests coincide would still stand on a lattice, just a wobbling one
     *  -- which a gale's whitecaps, sitting on those places, showed as rows and columns. Turned apart, they drift in
     *  and out of step across the sea, and the lattice is gone. */
    static final float[] TURN_COS=new float[TRAINS],TURN_SIN=new float[TRAINS];
    static {for(int t=0;t<TRAINS;t++) {TURN_COS[t]=(float)Math.cos(t*1.9);TURN_SIN[t]=(float)Math.sin(t*1.9);}}
    /** How far the warp moves train {@code t}'s phase, for a train whose wavenumber vector here is (kx,kz). */
    static float shift(int t,float wx,float wz,float kx,float kz) {
        return kx*(TURN_COS[t]*wx-TURN_SIN[t]*wz)+kz*(TURN_SIN[t]*wx+TURN_COS[t]*wz);
    }
    /** How much of its height a wind-sea band carries here: the sea is not equally rough everywhere, it comes in
     *  patches a few dozen blocks across, and a wave running through one grows and then fades. */
    static float gust(int t,float wx,float wz) {
        return t<WIND0?1:1+.38F*(TURN_SIN[t]*wx+TURN_COS[t]*wz)/WARP;
    }
    /** How far the warp moves a train's phase at a point: what anything timed to a crest the sheet draws -- a burst
     *  of spray at a cliff foot -- must add to the field's phase to land on that crest. */
    public static float warp(SurfField f,int train,float x,float z) {
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
        if(!f.holds(bx,bz)) return 0;
        float k=f.wave[train*f.cells()+f.index(bx,bz)];
        float wx=WARP*SurfNoise.value(SEED+501,x/WARP_SCALE,z/WARP_SCALE),wz=WARP*SurfNoise.value(SEED+502,x/WARP_SCALE,z/WARP_SCALE);
        return shift(train,wx,wz,k*f.dirX[train],k*f.dirZ[train]);
    }
    /** Schlick's R0 for air to water. */
    static final float R0=.02F;
    /** The most slope one band is drawn with: pi times a steepness of one in eighteen, a steep sea but a real one. */
    static final float SLOPE=(float)Math.PI/18;

    /** How much of a thing of size {@code size} survives being sampled every {@code spacing} blocks: all of it when it
     *  is five samples wide, none when it is two. Past that it is replaced by its average. */
    static float keep(float size,float spacing) {return SurfWaves.step(2.2F*spacing,4.5F*spacing,size);}
    /** The same for a noise, whose grain is about its own scale. */
    static float grain(float scale,float spacing) {return SurfWaves.step(1.1F*spacing,2.3F*spacing,scale);}

    /** The overlay at a point, wet side or dry, near a coast or out at sea: a packed ARGB, or 0 for nothing to draw.
     *  {@code cx,cz} are cell coordinates (a whole number is the centre of that block's column, so the corner of block
     *  (x,z) is (x-.5,z-.5)), {@code spacing} how far apart the points are sampled. */
    public static int surf(SurfField f,SurfFar far,Spot spot,SurfView v,float cx,float cz,float spacing) {
        float dx=cx+.5F-(float)v.eyeX,dz=cz+.5F-(float)v.eyeZ;
        return surf(f,far,spot,v,cx,cz,spacing,(float)Math.sqrt(dx*dx+dz*dz));
    }
    /** The same, told the point's distance from the eye across the ground. */
    public static int surf(SurfField f,SurfFar far,Spot spot,SurfView v,float cx,float cz,float spacing,float distance) {
        if(f==null) return 0;
        float x=cx+.5F,z=cz+.5F;
        float fade=v.fade(distance);
        if(fade<=0) return 0;
        float inner=Math.min(Math.min(x-f.originX,f.originX+f.size-x),Math.min(z-f.originZ,f.originZ+f.size-z));
        float near=far==null?1:SurfWaves.step(EDGE,EDGE+HANDOVER,inner);
        int c;
        if(near>=1) c=coast(f,spot,v,cx,cz,spacing);
        else if(near<=0) c=open(f,far,spot,v,cx,cz,spacing);
        else c=mix(open(f,far,spot,v,cx,cz,spacing),coast(f,spot,v,cx,cz,spacing),near);
        return fade>=1?c:scale(c,fade);
    }
    static int coast(SurfField f,Spot spot,SurfView v,float cx,float cz,float spacing) {
        if(!spot.at(f,cx,cz)) return 0;
        return spot.read(f.shore)>=0?water(f,spot,v,cx,cz,spacing):shore(f,spot,v,cx,cz);
    }

    /** The water side of a coast. */
    public static int water(SurfField f,Spot spot,SurfView v,float cx,float cz,float spacing) {
        float shoreDist=spot.read(f.shore);
        if(shoreDist<0) return 0;
        float depth=spot.read(f.depth);
        if(depth<.03F) return 0;
        int n=f.cells();
        float x=cx+.5F,z=cz+.5F;
        float hMax=0;
        for(int t=0;t<TRAINS;t++) {float h=spot.read(f.height,t*n);spot.h[t]=h;hMax=Math.max(hMax,h);}
        spot.begin(x,z);
        float white=0,breakMax=0;
        boolean caps=f.windSpeed>CAP_WIND;
        if(hMax>.004F) for(int t=0;t<TRAINS;t++) {
            float h=spot.h[t];
            if(h<.004F) continue;
            int o=t*n;
            // A small train riding a big one breaks when the big one does, but it is the big one's white that is seen.
            float weight=(float)Math.sqrt(h/hMax);
            float b=spot.read(f.breaking,o)*weight;
            breakMax=Math.max(breakMax,b);
            float ph=spot.readGrad(f.phase,o)+f.phaseBase[t]-v.clock[t];
            float kx=spot.gx,kz=spot.gz,k=(float)Math.sqrt(kx*kx+kz*kz);
            if(k<1e-4F) {k=spot.read(f.wave,o);kx=k*f.dirX[t];kz=k*f.dirZ[t];}
            ph+=shift(t,spot.wx,spot.wz,kx,kz);
            float th=wrap(ph);
            spot.wave(t,h*gust(t,spot.wx,spot.wz),th,ph,v.turns[t],kx,kz,k,spacing,x,z,f.dirX[t],f.dirZ[t],caps);
            if(b>0) {
                // A crest no narrower than the lattice that samples it: below the near lattice this is the authored
                // width and nothing changes, above it the line softens exactly as fast as it would otherwise alias,
                // and it dims by the same factor, so the light a crest carries does not grow with distance.
                float sigma=Math.max(.26F,k*spacing*.62F);
                float lip=SurfWaves.bell(th/(2.3F*sigma))*(.26F/sigma);
                float bore=th<0?Math.max(0,1+th/2.7F):0;
                bore*=bore;
                float strength=lip+.72F*bore;
                if(strength>.004F) {
                    // Which crest this is, counted through the clock's own turns so the key never jumps; and where
                    // along it, across the train's own deep-water direction, which labels a RAY rather than a point
                    // on a crest -- what a gap in a breaker line actually holds still while the crest runs through.
                    long id=Math.round(ph/TAU)-v.turns[t];
                    long key=SEED+id*0x9E3779B97F4A7C15L+t*7919L;
                    float along=x*-f.dirZ[t]+z*f.dirX[t];
                    float m=SurfNoise.value(key,along/29F,.5F)+.55F*grain(8,spacing)*SurfNoise.value(key+17,along/8F,.5F);
                    white+=b*SurfWaves.step(-.45F,.32F,m)*strength;
                }
            }
        }
        if(breakMax>0) {
            // The soup: past the break the wave is not a wave any more, and the water is white a good deal of the
            // time in patches that belong to the bottom. Counted ONCE for the whole sea, not once per train.
            float soup=SurfWaves.step(.8F,1F,breakMax);
            if(soup>0) white+=soup*(.16F+.22F*grain(3,spacing)*SurfNoise.value(SEED+91,x*.33F,z*.33F));
            // Foam already on the water: it gathers near the shore, drifts along it and shoreward, thins and dies.
            // Drawn as streaks rather than blobs, because that is how it lies -- combed into lines by the water.
            float near=SurfWaves.step(26F,1F,shoreDist);
            if(near>0) {
                float fn=v.flow(SEED+7,x,z,f.runX*1.2F,f.runZ*1.2F,18F,7F,-f.runZ,f.runX)
                        +.5F*grain(2.4F,spacing)*v.flow(SEED+8,x,z,f.runX*1.2F,f.runZ*1.2F,5.2F,2.4F,-f.runZ,f.runX);
                white+=breakMax*near*SurfWaves.step(.02F,.8F,fn)*.28F;
            }
        }
        white+=rapid(f,spot,v,x,z,spacing);
        return compose(spot,v,x,surfaceAt(f,spot),z,white,breakMax,f.windSpeed,f.runX,f.runZ,spacing,spot.riverLift);
    }

    static int open(SurfField f,SurfFar far,Spot spot,SurfView v,float cx,float cz,float spacing) {
        float x=cx+.5F,z=cz+.5F;
        int i=farCell(far,(int)Math.floor(x),(int)Math.floor(z));
        if(i<0) return 0;
        float toLand=far.toLand[i],y=far.surface[i];
        boolean sea=Math.abs(y-(f.seaLevel+SurfField.WATER_TOP))<.5F;
        float openness=SurfWaves.step(1F,SurfFar.OPEN,toLand);
        spot.begin(x,z);
        float wind=(float)Math.sqrt(Math.max(.03F,openness));
        for(int t=0;t<TRAINS;t++) {
            float h=f.openHeight[t]*(t<WIND0?(sea?.2F+.8F*openness:0):wind);
            if(h<.004F) continue;
            float k=DEEP_K[t],kx=k*f.dirX[t],kz=k*f.dirZ[t];
            // The coast field's own deep-water phase, continued: the same plane from the same corner.
            float ph=kx*(cx-f.originX)+kz*(cz-f.originZ)+shift(t,spot.wx,spot.wz,kx,kz)+f.phaseBase[t]-v.clock[t];
            spot.wave(t,h*gust(t,spot.wx,spot.wz),wrap(ph),ph,v.turns[t],kx,kz,k,spacing,x,z,f.dirX[t],f.dirZ[t],f.windSpeed>CAP_WIND);
        }
        float white=0;
        // At a distance a shore's surf is a white line, and it is drawn as one: the swell standing up in the last few
        // blocks and breaking on the beat of its own crests.
        if(sea&&toLand<4F) {
            float h=f.openHeight[SurfField.SWELL];
            float ph=DEEP_K[0]*(f.dirX[0]*(cx-f.originX)+f.dirZ[0]*(cz-f.originZ))
                    +shift(0,spot.wx,spot.wz,DEEP_K[0]*f.dirX[0],DEEP_K[0]*f.dirZ[0])+f.phaseBase[0]-v.clock[0];
            float beat=keep(TAU/DEEP_K[0],spacing);
            float pulse=beat*SurfWaves.step(.1F,1F,SurfWaves.cos(ph))+(1-beat)*.35F;
            float line=1-toLand/4F;
            white+=line*line*Math.min(1,h/.35F)*(.35F+.65F*pulse)*1.1F;
        }
        return compose(spot,v,x,y,z,white,0,f.windSpeed,f.runX,f.runZ,spacing,0);
    }
    /** A water cell touching the corner at (x,z), preferring the one the corner belongs to; -1 if none is open. */
    static int farCell(SurfFar far,int x,int z) {
        for(int k=0;k<4;k++) {
            int bx=x-(k&1),bz=z-(k>>1);
            if(!far.holds(bx,bz)) continue;
            int i=far.index(bx,bz);
            if(far.open(i)) return i;
        }
        return -1;
    }
    /** The water surface at a spot: the first of its corners that has one. */
    static float surfaceAt(SurfField f,Spot spot) {
        float s=f.surface[spot.i00];
        if(Float.isNaN(s)) s=f.surface[spot.i10];
        if(Float.isNaN(s)) s=f.surface[spot.i01];
        if(Float.isNaN(s)) s=f.surface[spot.i11];
        return Float.isNaN(s)?f.seaLevel+SurfField.WATER_TOP:s;
    }

    /** Everything that is not the coast: the whitecaps, the gale's streaks, the light off the surface, and the colour
     *  all of it makes over the white already gathered. */
    static int compose(Spot spot,SurfView v,float x,float y,float z,float white,float breakMax,float wind,
                       float runX,float runZ,float spacing,float riverLift) {
        // WHITECAPS. White horses start at about four metres a second and cover much of the sea in a gale. A wave breaks
        // white when it is too steep to stand, and in a sea of several bands that happens where their crests COINCIDE:
        // so the test is the combined crest steepness at this point, each band's slope summed on its own crest, against
        // the most it could be if every band's crest were here at once. The wind lowers the bar (a wind-driven crest
        // breaks at a steepness a swell would carry), which decides HOW MANY caps there are, never how white one is.
        // Each cap is a short stretch of one crest -- where the bands agree, and where that crest's own noise lets it --
        // with a patch of lace trailing down the back of the wave; and it is keyed to that crest, so it is born, runs
        // with its wave and dies with it instead of blinking on and off in one place.
        // And only on a sea the wind has had room to raise: the test above is of shape, and a ripple on a lagoon has
        // the same shape as an ocean wave. A sheltered bay stays calm however hard it blows over it.
        float capWind=SurfWaves.step(CAP_WIND,17F,wind)*SurfWaves.step(.08F,.3F,spot.wa);
        if(capWind>0&&spot.kk>1e-4F) {
            float steep=spot.ck/spot.kk;
            float capAt=mix(.86F,.42F,capWind);
            float capped=SurfWaves.step(capAt,capAt+.14F,steep);
            float env=(float)Math.sqrt(spot.wc*spot.wc+spot.ws*spot.ws)/Math.max(spot.wa,1e-4F);
            float trailAt=mix(.8F,.36F,capWind),spilled=SurfWaves.step(trailAt,trailAt+.25F,env);
            if(capped>0||spilled>0) {
                float phi=(float)Math.atan2(spot.ws,spot.wc);
                float trail=phi<0&&phi>-2.1F?(1+phi/2.1F)*(1+phi/2.1F):0;
                if(trail>0) trail*=spilled*(.15F+.45F*SurfWaves.step(-.25F,.55F,
                        SurfNoise.value(spot.domKey+7,spot.domAlong/1.7F,phi*1.4F)*grain(1.7F,spacing)));
                float shape=mix(.12F*spilled,2.2F*capped+trail,keep(TAU/Math.max(spot.domK,1e-3F),spacing));
                // Broken along the crest, and across it by which crest it is: a storm sea is patched with white, not
                // ruled with it.
                float m=SurfNoise.value(spot.domKey,spot.domAlong/7F,.5F)*grain(7F,spacing)
                        +.5F*grain(2.6F,spacing)*SurfNoise.value(spot.domKey+3,spot.domAlong/2.6F,.5F);
                float patch=SurfWaves.step(mix(.15F,-.35F,capWind),mix(.6F,.3F,capWind),m);
                white+=Math.min(1,capWind*12)*shape*patch*(1-breakMax)*1.5F;
            }
        }
        // A GALE lays the foam out in streaks down the wind, and they drift with it.
        float gale=SurfWaves.step(12F,21F,wind);
        if(gale>0) {
            // Bent by the same warp as the crests, so they wander as foam lanes do, and only where a patch of the sea
            // is carrying them, so they come and go down the wind rather than ruling the whole sea in lines.
            float s=v.flow(SEED+141,x+spot.wz*1.6F,z-spot.wx*1.6F,runX*3.5F,runZ*3.5F,22F,3.2F,runX,runZ)*grain(3.2F,spacing);
            float lane=v.flow(SEED+143,x,z,runX*3.5F,runZ*3.5F,30F,30F,runX,runZ);
            white+=gale*SurfWaves.step(.25F,.8F,s)*SurfWaves.step(-.2F,.5F,lane)*.3F*(1-breakMax);
        }
        // THE SURFACE. What a sloped facet sends back that a flat one would not.
        float lift=0,glint=0;
        float dx=x-(float)v.eyeX,dy=y-(float)v.eyeY,dz=z-(float)v.eyeZ;
        if(dy<-.05F) {
            float d=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
            float vx=dx/d,vy=dy/d,vz=dz/d;
            float sx=spot.sx,sz=spot.sz,nl=1/(float)Math.sqrt(1+sx*sx+sz*sz);
            float cosV=(vx*sx-vy+vz*sz)*nl;
            lift=(schlick(cosV)-schlick(-vy))*1.6F;
            if(v.sun>0&&v.sunY>.01F) {
                float hx=v.sunX-vx,hy=v.sunY-vy,hz=v.sunZ-vz,hl=1/(float)Math.sqrt(hx*hx+hy*hy+hz*hz);
                hx*=hl;hy*=hl;hz*=hl;
                float hn=(-hx*sx+hy-hz*sz)*nl;
                if(hn>.05F) {
                    // Cox and Munk: the sea's unresolved slopes spread the sun into a path, wider in more wind; the
                    // bands too fine to draw here are part of that spread, which is what keeps the glitter from
                    // sparkling on the lattice at a distance.
                    float sigma2=.004F+.0022F*wind+spot.rough;
                    float tan2=(1-hn*hn)/(hn*hn);
                    float p=(float)Math.exp(-tan2/sigma2)/(3.1416F*sigma2);
                    glint=v.sun*p*schlick(-(hx*vx+hy*vy+hz*vz))/(4*Math.max(.12F,-vy));
                }
            }
        }
        return blend(white,lift,riverLift,glint);
    }

    static final float FOAM_PHASE=SurfView.FLOW;

    /** R396. Whitewater: what a river does that a lake does not.
     *
     *  Everything here is driven by {@link SurfField#stream}, which reads the gradient, the discharge and the
     *  roughness out of the blocks and gives back the speed, the Froude number, how broken the water is and where it
     *  is sheltered. Five things are drawn from those, and each is a different KIND of white:
     *
     *  1. BROKEN WATER, streaked out along the flow and travelling with it. This is the body of a rapid, and its
     *     amount is the stream power the river is spending -- so a riffle is a scatter of it and a steep boulder
     *     rapid is white from bank to bank, without either being named anywhere.
     *  2. STANDING WAVES, which hold their place while the water goes through them. They are drawn against the
     *     distance downstream of whatever made them, which is a field fixed in the ground, so they cannot drift; and
     *     they only stand where the water is shooting, because that is the only water they can stand in.
     *  3. THE HOLE behind a boulder and the FOAM in the eddy past it: one white and loud, the other slack, where
     *     the foam gathers, turns and dies.
     *  4. THE TONGUE at the head of a drop: fast, smooth, and the one place in a rapid with NO foam on it, which is
     *     what makes it read as a tongue rather than as a gap.
     *  5. Bank slack, where a river's foam collects against the still water at the edge.
     *
     *  Returns the white to be added to whatever the sea was already doing at this point, so a river running into surf
     *  is both at once rather than one of them winning. */
    static float rapid(SurfField f,Spot spot,SurfView v,float x,float z,float spacing) {
        spot.riverLift=0;
        float broken=spot.read(f.broken),slack=spot.read(f.slack);
        if(broken<.01F&&slack<.05F) return 0;
        float fx=spot.read(f.flowX),fz=spot.read(f.flowZ);
        float len=(float)Math.sqrt(fx*fx+fz*fz);
        if(len<1e-4F) return 0;
        fx/=len;fz/=len;
        float speed=spot.read(f.speed),froude=spot.read(f.froude);
        float along=x*fx+z*fz;
        // The foam travels with the water, a new pattern each cycle.
        float run=Math.max(.6F,speed)*SurfView.FLOW;
        // Nothing here is drawn finer than about four blocks. The corners of the quads are a block apart, so a
        // noise on a two-block lattice is sampled twice a cycle and comes out as speckle rather than as foam -- the
        // first rapid drawn this way looked like static on a television and not like water at all.
        float streak=v.flow(SEED+311,x,z,fx*run,fz*run,11F,3.4F,fx,fz);
        float fine=v.flow(SEED+313,x,z,fx*run,fz*run,4.5F,2.6F,fx,fz)*grain(2.6F,spacing);
        // Squared, because broken water is not a tint that fades in: a rapid is WHITE and a glide is water. The
        // first version read as a pale blue wash over everything at once, which is what a linear ramp of foam looks
        // like -- never white anywhere, never clear anywhere.
        float white=broken*broken*2.6F*(.55F+.45F*streak)+broken*.35F*fine;

        // Standing waves, against the distance downstream of the thing that made them. A wave that stands needs
        // shooting water to stand in: below a Froude number of about one the disturbance simply runs away upstream.
        // Standing waves form below whatever made them, and a riser makes them as surely as a boulder does: the
        // train below a two-block drop is the most obvious standing water in any river. So the distance they are
        // measured against is to the nearer of the two.
        float behind=Math.min(spot.read(f.behind),spot.read(f.fromLip));
        float stand=SurfWaves.step(.45F,1.0F,froude);
        if(stand>0&&behind<=SurfField.WAKE) {
            // Spacing is set by the speed: 2 pi v^2 / g is how far apart a train of standing waves sits.
            float wavelength=Math.min(11,Math.max(2.4F,TAU*speed*speed/SurfWaves.G));
            float wavePhase=(behind-.55F*wavelength)/wavelength*TAU;
            float crest=SurfWaves.cos(wavePhase)*keep(wavelength,spacing);
            float run2=stand*SurfWaves.step(SurfField.WAKE,1.2F,behind);
            white+=run2*Math.max(0,crest)*.5F*(.6F+.4F*fine);
            // The back of a standing wave is a dark trough, which is most of what makes it read as a wave.
            spot.riverLift=run2*crest*.9F+sheenOf(broken,slack,fine);
        } else spot.riverLift=sheenOf(broken,slack,fine);
        // The eddy: foam gathers, turns slowly and dies, and it does not stream.
        if(slack>.05F) {
            float slow=v.flow(SEED+317,x,z,-fx*.5F*SurfView.FLOW,-fz*.5F*SurfView.FLOW,6.2F,6.2F,1,0);
            white+=slack*SurfWaves.step(-.1F,.7F,slow)*.5F;
        }
        // THE TONGUE is drawn by taking the foam AWAY: it is not a white thing, it is the absence of white in the
        // middle of white, with the surface of it drawn out in long smooth lines down the flow. Most of the work is
        // done in the field, which takes the broken water out of it; what is left here is its sheen.
        float tongue=spot.read(f.tongue);
        if(tongue>0) {
            white*=1-.9F*tongue;
            spot.riverLift=spot.riverLift*(1-tongue)+tongue*(.30F+.25F*v.flow(SEED+319,x,z,fx*run,fz*run,9F,3.5F,fx,fz));
        }
        return white;
    }
    /** A river that is not breaking still shows its own surface moving. */
    static float sheenOf(float broken,float slack,float fine) {return (1-slack)*(.35F+.65F*broken)*fine*.55F;}

    /** R379. The dry side: swash, backwash, wet sand, and the foam both of them leave.
     *
     *  A broken wave does not stop at the waterline. It runs up the sand as a thin sheet, thins, stops, and drains
     *  back down it, and the next one meets that draining water on its way. All of that is one number per ray: the
     *  phase AT THE WATERLINE, carried inland unchanged, which says when the wave that threw this sheet broke. From
     *  it comes how far the edge of the water has got to right now -- fast up, slower back, as the run-up of a real
     *  wave is -- and everything else is drawn against that edge:
     *
     *  - the SHEET behind the edge, thicker near the sea and thinner where it is running out;
     *  - a bright line of FOAM at the edge itself, brightest going up and thinner coming back;
     *  - WET SAND up to the highest the water has been getting, dark and drying at its top, with the line ragged
     *     along the shore because a constant offset from the waterline is a machine-made edge;
     *  - and on ROCK none of the running up at all: a wave against a cliff foot throws white and does not climb.
     *
     *  Five trains now run up the same sand, each on its own clock: the swell's long sheets and the wind sea's short
     *  ones between them, which is what a real swash zone is -- the sheet never quite drains before the next arrives.
     *  Each is weighted by its share of the sea, so the small ones add movement without adding white. */
    public static int shore(SurfField f,Spot spot,SurfView v,float cx,float cz) {
        float shoreDist=spot.read(f.shore);
        if(shoreDist>=0||shoreDist<-SWASH) return 0;
        float inland=-shoreDist;
        int n=f.cells(),flags=f.flagsAt(cx,cz);
        if((flags&SurfField.UNLOADED)!=0) return 0;
        boolean rock=(flags&SurfField.SANDY)==0;
        float x=cx+.5F,z=cz+.5F;
        float slope=spot.read(f.slope);
        // R396. Rock standing barely out of a river has water running over it, not up it. It is the same white as
        // the water beside it and it flickers, because what is on top of it is a sheet a few centimetres thick
        // being torn apart -- and it is drawn before the sea's swash is even considered, because a boulder in a
        // rapid has no tide and no waves.
        float over=spot.read(f.broken)*spot.read(f.rock)*SurfWaves.step(1.2F,2.6F,spot.read(f.speed));
        if(over>.04F) {
            float wash=over*(.45F+.5F*SurfNoise.value(SEED+341,x*.55F+spot.read(f.flowX)*v.chaos*2.2F,
                    z*.55F+spot.read(f.flowZ)*v.chaos*2.2F));
            // Capped well short of opaque: a boulder with water running over it is still a boulder, and painting it
            // white to the edges turned a rapid into a field of sugar cubes.
            int a=byte255(Math.min(.58F,(1-(float)Math.exp(-wash*1.6F))*.7F));
            if(a>3) return (a<<24)|0xF6FCFF;
        }
        float hMax=0;
        for(int i=0;i<TRAINS;i++) {float h=spot.read(f.height,i*n);spot.h[i]=h;hMax=Math.max(hMax,h);}
        spot.begin(x,z);
        float sheet=0,foam=0,reachMax=0,running=0;
        for(int i=0;i<TRAINS;i++) {
            float hb=spot.h[i];
            if(hb<.025F) continue;
            float share=(float)Math.sqrt(hb/hMax);
            float along=x*-f.dirZ[i]+z*f.dirX[i];
            // The reach the wave brought, cut down by the ground it has to climb: no wave throws water much above
            // its own height up a face, so where the ground is steep the sheet stops well short of what it carried.
            // Ragged along the shore, so the wrack line the wet sand ends at is a line the sea drew.
            float carried=spot.read(f.runup,i*n);
            float breakHeight=carried/.95F;
            breakHeight=breakHeight*breakHeight/SurfWaves.deepLength(SurfField.PERIOD[i]);
            float reach=Math.min(carried,1.7F*breakHeight/slope)*(1+.28F*SurfNoise.value(SEED+53,along/11F,i*3.3F));
            if(rock) reach*=.55F;
            reachMax=Math.max(reachMax,reach);
            float kw=spot.read(f.wave,i*n);
            float th=wrap(spot.read(f.landPhase,i*n)+f.phaseBase[i]-v.clock[i]+shift(i,spot.wx,spot.wz,kw*f.dirX[i],kw*f.dirZ[i]));
            float u=-th;
            if(u<=0) continue;
            // Up in a third of the half-cycle, back over the rest of it. A swash that went up and down at the same
            // rate reads as a pulsing band; the whole look of a beach is in that asymmetry.
            boolean back=u>1.15F;
            float edge=reach*(back?1-SurfWaves.step(1.15F,(float)Math.PI,u):SurfWaves.step(0,1.15F,u));
            if(back) running=Math.max(running,share);
            if(inland>=edge) continue;
            float thin=1-inland/Math.max(edge,.01F);
            float d=edge-inland;
            if(back) {
                // Backwash: a thinner sheet running the other way, combed into lace by the sand under it, and its
                // own edge is a lip rather than a front.
                sheet+=(.3F+.7F*thin)*share;
                foam+=(.26F*SurfWaves.step(.15F,.8F,SurfNoise.value(SEED+73,along/2.2F,inland/6F))
                      +SurfWaves.bell(d/1.9F)*.38F)*share;
            } else {
                // Uprush: a broken wave still running, so the whole sheet is white and not only its front.
                sheet+=(.62F+.38F*thin)*share;
                foam+=((.34F+.3F*thin)*(.55F+.45F*SurfNoise.value(SEED+71,along/3F,inland/3F))
                      +SurfWaves.bell(d/2F)*.85F*(rock?1.6F:1))*share;
            }
        }
        if(reachMax<=0) return 0;
        // The sand stays dark where the water has been. It dries from the top down, so the band's landward edge is
        // where the highest recent swash reached and it fades over a block or two rather than ending at a line.
        float wet=SurfWaves.step(reachMax+1.8F,reachMax-1.4F,inland)*(.55F+.45F*(1-Math.min(1,inland/Math.max(reachMax,1))));
        if(rock) wet*=.5F;
        // Foam stranded on the wet sand, and the lace the backwash combs it into.
        float along=x*-f.runZ+z*f.runX;
        if(running>0) foam+=running*SurfWaves.step(.35F,.85F,SurfNoise.value(SEED+67,along/3.5F,inland/9F))*.28F
                *SurfWaves.step(reachMax,reachMax*.15F,inland);
        // A sheet of water lying on sand does not lighten it: water on sand is dark; only the foam is white. So the
        // two darkenings are one, taking whichever is deeper, and the foam goes over it.
        float film=Math.min(1,sheet);
        float dark=Math.max(wet,film);
        float fa=Math.min(1,foam)*.86F;
        float da=dark*(rock?.22F:.42F)*(1-fa);
        float a=fa+da;
        if(a<.012F) return 0;
        // Standing water reads a little colder than merely damp sand.
        float dr=mix(.21F,.27F,film),dg=mix(.17F,.35F,film),db=mix(.13F,.38F,film);
        float r=(fa+dr*da)/a,g=(fa+dg*da)/a,b=(fa+db*da)/a;
        return (byte255(a)<<24)|(byte255(r)<<16)|(byte255(g)<<8)|byte255(b);
    }

    /** How high a wave throws water up a vertical face, as a multiple of its own height at the foot of it. */
    static final float THROW=1.9F;
    /** How far up a face the wash is drawn at all, in blocks. */
    public static final float WALL=5;

    /** R379. The face of the rock, which is the other half of a coast.
     *
     *  A wave that meets sand runs up it; a wave that meets rock has nowhere to run, so it goes up instead. The same
     *  breaking height and the same waterline clock drive both -- there is no separate kind of wave for a cliff --
     *  but here the reach is vertical, the water does not linger, and what is left behind is a wet black band on the
     *  rock rather than a sheet lying on sand.
     *
     *  {@code cx,cz} is the WATER beside the face, because that is where the wave is; {@code above} is the height up
     *  the face, in blocks from the water's own surface; {@code faceX,faceZ} which way the face looks (a unit vector
     *  out of the rock into the water), so a river can tell the side it is hitting from the side it runs away from. */
    public static int cliff(SurfField f,float cx,float cz,SurfView v,float above,float faceX,float faceZ) {
        var spot=new Spot();
        if(!spot.at(f,cx,cz)) return 0;
        int n=f.cells();
        float river=hitRock(f,spot,cx,cz,v,above,faceX,faceZ);
        float white=0,wetMax=0,hMax=0;
        float x=cx+.5F,z=cz+.5F;
        for(int i=0;i<TRAINS;i++) {float h=spot.read(f.height,i*n);spot.h[i]=h;hMax=Math.max(hMax,h);}
        spot.begin(x,z);
        for(int i=0;i<TRAINS;i++) {
            float hb=spot.h[i];
            if(hb<.04F) continue;
            float share=(float)Math.sqrt(hb/hMax);
            float along=x*-f.dirZ[i]+z*f.dirX[i];
            float b=spot.read(f.breaking,i*n);
            float reach=THROW*hb*(.55F+.45F*b)
                    *(1+.3F*SurfNoise.value(SEED+81,along/9F,.5F)+.16F*SurfNoise.value(SEED+82,along/2.6F,.5F));
            wetMax=Math.max(wetMax,reach);
            float kw=spot.read(f.wave,i*n);
            float th=wrap(spot.read(f.landPhase,i*n)+f.phaseBase[i]-v.clock[i]+shift(i,spot.wx,spot.wz,kw*f.dirX[i],kw*f.dirZ[i]));
            float u=-th;
            if(u<=0) continue;
            // Up in a quarter of a second and gone: water thrown at rock does not linger the way a sheet on sand does.
            float lift=u<.8F?SurfWaves.step(0,.8F,u):1-SurfWaves.step(.8F,2.4F,u);
            float top=reach*lift;
            if(above>top) {
                // Above the top of the throw there is still spray coming off it, thinning fast.
                float over=above-top;
                white+=SurfWaves.bell(over/1.1F)*.45F*lift*share
                        *SurfWaves.step(.1F,.75F,SurfNoise.value(SEED+83,along/1.8F,above/1.4F));
                continue;
            }
            white+=(.62F+.5F*(1-above/Math.max(top,.05F)))*(.68F+.32F*SurfNoise.value(SEED+84,along/2.6F,above/2F))*share;
        }
        if(wetMax<=0&&river<=0) return 0;
        // Rock stays black where the sea keeps hitting it, and the line that band ends at is the most reliable mark
        // of how loud a shore is that you can see at low water.
        float wet=wetMax<=0?0:SurfWaves.step(wetMax*1.15F,wetMax*.4F,above);
        white+=river;
        float fa=(1-(float)Math.exp(-Math.max(0,white)*1.2F))*.85F;
        float da=wet*.34F*(1-fa);
        float a=fa+da;
        if(a<.012F) return 0;
        float r=(fa+.17F*da)/a,g=(fa+.17F*da)/a,b=(fa+.19F*da)/a;
        return (byte255(a)<<24)|(byte255(r)<<16)|(byte255(g)<<8)|byte255(b);
    }

    /** R396. What a river does to a rock standing in it.
     *
     *  A boulder in a rapid is hit on one side and sheltered on the other, and the two look nothing alike. On the
     *  side the flow arrives at, the water piles into a PILLOW and climbs it: the height it climbs is the velocity
     *  head, v squared over twice gravity. Above the pillow is spray, thrown off the top of it and thinning fast. On
     *  the sheltered side there is no pillow and no spray: there is the hole, and that is drawn on the water.
     *
     *  Unlike the sea's wash, none of this has a clock in it. A river does not arrive in sets; it is doing this all
     *  the time, and what moves is the spray coming off the top. */
    static float hitRock(SurfField f,Spot spot,float cx,float cz,SurfView v,float above,float faceX,float faceZ) {
        float speed=spot.read(f.speed);
        if(speed<1.1F||faceX==0&&faceZ==0) return 0;
        float fx=spot.read(f.flowX),fz=spot.read(f.flowZ);
        float len=(float)Math.sqrt(fx*fx+fz*fz);
        if(len<1e-4F) return 0;
        // How squarely the flow meets this face. A face looking upstream takes all of it; one looking across takes
        // some; one looking downstream takes none, and is in the lee.
        float meets=-(faceX*fx+faceZ*fz)/len;
        if(meets<=.05F) return 0;
        float pillow=speed*speed/(2*SurfWaves.G)*meets;
        if(pillow<.12F) return 0;
        float x=cx+.5F,z=cz+.5F,t=v.chaos;
        float body=SurfWaves.step(pillow*1.1F,pillow*.25F,above);
        // The top of the pillow is where the spray comes off, and it does not hold still.
        float over=above-pillow;
        float spray=over<=0?0:SurfWaves.bell(over/(.5F+pillow))
                *SurfWaves.step(.05F,.7F,SurfNoise.value(SEED+331,x*.9F+t*2.6F,z*.9F+above*1.4F))*meets;
        return Math.min(1.1F,body*(.42F+.3F*SurfNoise.value(SEED+333,x*.7F,z*.7F+t*1.7F))+spray*.75F);
    }

    /** Foam over the light off the surface, as one colour with one alpha: the quad is drawn once, and everything that
     *  happens on it happens here rather than as a second quad over the first.
     *
     *  Bottom to top: the SURFACE (brighter than flat water where a facet sends back more sky, darker where it sends
     *  back less), the river's own sheen, the SUN, and the FOAM. Thin foam is not white -- it is the water seen through
     *  it -- so the colour walks from a grey-blue to white as it thickens. The surface is deliberately bounded: it is a
     *  modulation of water that is already drawn, and where the sea is flat it is exactly nothing. */
    static int blend(float white,float lift,float riverLift,float glint) {
        float r=0,g=0,b=0,a=0;
        // The surface. Light where a facet returns more of the sky than flat water, dark where it returns less.
        // Saturating softly, so a steep facet is brighter than a gentle one and never a flat plateau of the limit.
        float la=lift>0?.3F*lift/(.3F+lift):.24F*-lift/(.24F-lift);
        if(la>.002F) {
            // The sky at a low angle, a shade bluer than foam so a whitecap still stands out of the light round it.
            if(lift>0) {r=.72F*la;g=.84F*la;b=.97F*la;} else {r=.03F*la;g=.13F*la;b=.2F*la;}
            a=la;
        }
        // The river's own sheen, as it always was.
        float ra=riverLift>0?Math.min(.155F,riverLift*.145F):Math.min(.105F,-riverLift*.10F);
        if(ra>.002F) {
            float cr=riverLift>0?.94F:.24F,cg=riverLift>0?.98F:.36F,cb=riverLift>0?1F:.50F;
            r=cr*ra+r*(1-ra);g=cg*ra+g*(1-ra);b=cb*ra+b*(1-ra);a=ra+a*(1-ra);
        }
        // The sun.
        float ga=Math.min(.8F,glint);
        if(ga>.004F) {r=ga+r*(1-ga);g=.96F*ga+g*(1-ga);b=.86F*ga+b*(1-ga);a=ga+a*(1-ga);}
        // Soft saturation rather than a clamp. Several things add into one number, and near a shore they add past one
        // over a wide band; a hard clamp made that band a flat white sheet with the bores invisible inside it.
        float fa=white>0?(1-(float)Math.exp(-white*1.15F))*.9F:0;
        if(fa>.002F) {
            float thin=Math.min(1,Math.max(0,white));
            float fr=.78F+.22F*thin,fg=.86F+.14F*thin,fb=.91F+.09F*thin;
            r=fr*fa+r*(1-fa);g=fg*fa+g*(1-fa);b=fb*fa+b*(1-fa);a=fa+a*(1-fa);
        }
        if(a<.012F) return 0;
        return (byte255(a)<<24)|(byte255(r/a)<<16)|(byte255(g/a)<<8)|byte255(b/a);
    }
    static float schlick(float cos) {
        float m=1-Math.max(0,Math.min(1,cos)),m2=m*m;
        return R0+(1-R0)*m2*m2*m;
    }
    /** Two packed colours mixed by {@code t}, weighted by alpha so a clear one does not drag the other toward black. */
    static int mix(int c0,int c1,float t) {
        float a0=(c0>>>24)*(1-t),a1=(c1>>>24)*t,a=a0+a1;
        if(a<.5F) return 0;
        int r=Math.round(((c0>>16&255)*a0+(c1>>16&255)*a1)/a),g=Math.round(((c0>>8&255)*a0+(c1>>8&255)*a1)/a);
        int b=Math.round(((c0&255)*a0+(c1&255)*a1)/a);
        return Math.min(255,Math.round(a))<<24|r<<16|g<<8|b;
    }
    /** A packed colour at (u,v) inside a quad from its four corners, weighted by alpha as the rasteriser would. */
    static int bilinear(int c00,int c10,int c11,int c01,float u,float v) {
        float w00=(1-u)*(1-v),w10=u*(1-v),w11=u*v,w01=(1-u)*v;
        float a00=(c00>>>24)*w00,a10=(c10>>>24)*w10,a11=(c11>>>24)*w11,a01=(c01>>>24)*w01,a=a00+a10+a11+a01;
        if(a<.5F) return 0;
        float r=((c00>>16&255)*a00+(c10>>16&255)*a10+(c11>>16&255)*a11+(c01>>16&255)*a01)/a;
        float g=((c00>>8&255)*a00+(c10>>8&255)*a10+(c11>>8&255)*a11+(c01>>8&255)*a01)/a;
        float b=((c00&255)*a00+(c10&255)*a10+(c11&255)*a11+(c01&255)*a01)/a;
        return Math.min(255,Math.round(a))<<24|Math.round(r)<<16|Math.round(g)<<8|Math.round(b);
    }
    static int scale(int c,float k) {
        int a=Math.round((c>>>24)*k);
        return a<=0?0:a<<24|(c&0xFFFFFF);
    }
    static float mix(float a,float b,float t) {return a+(b-a)*t;}
    static int byte255(float v) {int i=Math.round(v*255);return i<0?0:i>255?255:i;}
    /** Into -PI..PI. */
    static float wrap(float a) {return a-TAU*(float)Math.floor(a/TAU+.5F);}
}
