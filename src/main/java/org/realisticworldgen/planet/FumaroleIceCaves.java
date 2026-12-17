package org.realisticworldgen.planet;

import java.util.*;

/** VX-10. FUMAROLE ICE CAVES: a fumarole under an ice-capped cone melts the ice from beneath. Where the bare, warm ground round a vent
 *  (the {@link Volcanoes#VENT_MELT} blocks VO-23 keeps free of snow) meets the ice cap of a large cone, a steam-warmed gallery runs under the
 *  ice: a sunken entrance trench in the bare ground, a winding tunnel with a blue-ice vault, and at its far, colder end a domed chamber with a
 *  meltwater pool, blue-ice pillars, hanging ice and packed-ice stalagmites. The ceiling is always the ice cap itself (at least
 *  {@link #ROOF} blocks of it, deepest layers blue ice), so the cave exists only where the cap does.
 *
 *  <p>PURE: the cave reads a {@link Terrain} (ground height, ice-cap thickness, dryness per column) and the vents; production wraps the
 *  planet model (the same {@code ground} and {@code snowCover} the generator lays), tests hand it a synthetic cone. Every block is a vanilla
 *  block (blue ice, packed ice, water, gravel); no block is invented. The gallery is never a straight tube: its heading winds as a slow sine
 *  of at most {@link #AMP_MAX} radians off the mean heading, so no turn is sharper than a few degrees per block and none is a right angle.
 *  The floor follows the ice base and never steps more than one block between neighbours, so the gallery can be walked. */
public final class FumaroleIceCaves {
    /** What a block of the cave is: {@code KEEP} leaves the world's own block. */
    public enum Code {KEEP,AIR,WATER,GLAZE,FLOOR_ICE,FLOOR_GRAVEL,PILLAR,SPIKE,HANG;
        public boolean hollow() {return this==AIR||this==WATER;}}
    /** The ground the cave is cut in: top solid block + 1 (the model's {@code top(sea)}), the thickness of an ICE cap (0 where none or only snow),
     *  and whether the column is dry land. */
    public interface Terrain {
        int ground(int x,int z);
        int ice(int x,int z);
        boolean dry(int x,int z);
    }
    /** Blocks of ice left over the highest air of the cave (the cap's top block is {@code ground - 1}). */
    public static final int ROOF=2;
    public static final int TUNNEL_H=5,CHAMBER_H=9,MIN_LEN=14,MAX_LEN=44;
    /** The heading's largest swing off its mean, radians (about 31 degrees): with a wavelength of 8 to 13 blocks the heading changes by at most
     *  AMP_MAX / wave = about 4 degrees per block. */
    public static final double AMP_MAX=.8,AMP_MIN=.55;
    static final int HEADINGS=16,CHAMBER_MAX=12,SEARCH_START=Volcanoes.VENT_MELT+1,SEARCH_END=Volcanoes.VENT_MELT+9;
    static final long SALT=0xF1CEC4FEL;
    /** Largest reach of a body from its vent, blocks (for the chunk gate). */
    public static final int REACH=SEARCH_END+MAX_LEN+14;

    /** One column of the cave: the highest and lowest air, and what stands in it. */
    static final class Col {
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE,waterTop=Integer.MIN_VALUE,spike,hang;
        boolean trench,chamber,cold,pillar;
        double best=Double.MAX_VALUE;
    }
    /** One cave body. {@code length} is the roofed gallery's arc length in blocks. */
    public static final class Body {
        public final int id,edifice,ventX,ventZ,mouthX,mouthZ,minX,maxX,minZ,maxZ,minY,maxY;
        public final double length;
        /** The centreline, one cell per step from the trench's start to the chamber's far end, with the index of the mouth and the chamber's first cell. */
        public final int[] pathX,pathZ;public final int mouth,chamberStart;
        final Map<Long,Col> cols;
        Body(int id,int edifice,int vx,int vz,double length,int[] px,int[] pz,int mouth,int chamberStart,Map<Long,Col> cols) {
            this.id=id;this.edifice=edifice;ventX=vx;ventZ=vz;this.length=length;pathX=px;pathZ=pz;this.mouth=mouth;this.chamberStart=chamberStart;this.cols=cols;
            mouthX=px[mouth];mouthZ=pz[mouth];
            int x0=Integer.MAX_VALUE,x1=Integer.MIN_VALUE,z0=Integer.MAX_VALUE,z1=Integer.MIN_VALUE,y0=Integer.MAX_VALUE,y1=Integer.MIN_VALUE;
            for(var e:cols.entrySet()) {
                int x=unpackX(e.getKey()),z=unpackZ(e.getKey());var c=e.getValue();
                x0=Math.min(x0,x);x1=Math.max(x1,x);z0=Math.min(z0,z);z1=Math.max(z1,z);y0=Math.min(y0,c.lo);y1=Math.max(y1,c.hi);
            }
            minX=x0-1;maxX=x1+1;minZ=z0-1;maxZ=z1+1;minY=y0-1;maxY=y1+1;
        }
        public Set<Long> chunks() {
            var out=new HashSet<Long>();
            for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++)for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++)out.add(CaveRegistry.chunk(cx,cz));
            return Set.copyOf(out);
        }
        /** The highest air of a column of the roofed gallery or chamber, or MIN_VALUE where there is none or the column is the open trench. */
        public int roofedTop(int x,int z) {var c=cols.get(pack(x,z));return c==null||c.trench?Integer.MIN_VALUE:c.hi;}
        public boolean trench(int x,int z) {var c=cols.get(pack(x,z));return c!=null&&c.trench;}
        public int columns() {return cols.size();}
        public boolean chamber(int x,int z) {var c=cols.get(pack(x,z));return c!=null&&c.chamber;}
    }

    static long pack(int x,int z) {return (long)x<<32^(z&0xFFFFFFFFL);}
    static int unpackX(long k) {return (int)(k>>32);}
    static int unpackZ(long k) {return (int)k;}

    // ------------------------------------------------------------------------------------------------------------------ planning

    /** The best cave from one vent: the longest of {@link #HEADINGS} winding headings that stay under ice, or null. Pure in (terrain, seed, vent). */
    public static Body plan(Terrain raw,long seed,int id,int edifice,int vx,int vz) {
        Terrain t=cached(raw);
        Body best=null;
        for(int k=0;k<HEADINGS;k++) {
            long hs=Noise.mix(seed^(k+1)*0x9E3779B97F4A7C15L);
            double theta=(k+Noise.unit(hs^1))*2*Math.PI/HEADINGS;
            var b=tryHeading(t,hs,id,edifice,vx,vz,theta);
            if(b!=null&&(best==null||b.length>best.length)) best=b;
        }
        return best;
    }

    /** One planning call asks the same columns many times (sixteen headings, overlapping discs): remember them. */
    private static Terrain cached(Terrain raw) {
        var ground=new HashMap<Long,Integer>();var ice=new HashMap<Long,Integer>();var dry=new HashMap<Long,Boolean>();
        return new Terrain() {
            @Override public int ground(int x,int z) {return ground.computeIfAbsent(pack(x,z),k->raw.ground(x,z));}
            @Override public int ice(int x,int z) {return ice.computeIfAbsent(pack(x,z),k->raw.ice(x,z));}
            @Override public boolean dry(int x,int z) {return dry.computeIfAbsent(pack(x,z),k->raw.dry(x,z));}
        };
    }

    private static Body tryHeading(Terrain t,long hs,int id,int edifice,int vx,int vz,double theta0) {
        double amp=AMP_MIN+(AMP_MAX-AMP_MIN)*Noise.unit(hs^2),wave=8+5*Noise.unit(hs^3),phase=2*Math.PI*Noise.unit(hs^4);
        int steps=SEARCH_END+MAX_LEN+1;
        int[] X=new int[steps+1],Z=new int[steps+1];
        double px=vx+.5,pz=vz+.5;
        for(int s=0;s<=steps;s++) {
            X[s]=(int)Math.floor(px);Z[s]=(int)Math.floor(pz);
            double th=theta0+amp*Math.sin(s/wave+phase);
            px+=Math.cos(th);pz+=Math.sin(th);
        }
        int m=-1;
        for(int s=SEARCH_START;s<=SEARCH_END;s++) if(roofed(t,X[s],Z[s])) {m=s;break;}
        if(m<0) return null;
        int e=m;
        while(e+1<=steps&&roofed(t,X[e+1],Z[e+1])&&Math.abs(t.ground(X[e+1],Z[e+1])-t.ground(X[e],Z[e]))<=1) e++;
        int len=e-m+1;
        if(len<MIN_LEN) return null;
        int chL=Math.min(CHAMBER_MAX,len*2/5),chStart=e-chL+1;
        // Floor: the tunnel hangs TUNNEL_H under the ice's airTop, the chamber is flat at its lowest dome, and neighbours never differ by more than one.
        int[] f=new int[steps+1];
        for(int s=m;s<=e;s++) f[s]=t.ground(X[s],Z[s])-1-ROOF-TUNNEL_H+1;
        int fc=Integer.MAX_VALUE;
        for(int s=chStart;s<=e;s++) fc=Math.min(fc,t.ground(X[s],Z[s])-1-ROOF-CHAMBER_H+1);
        for(int s=chStart;s<=e;s++) f[s]=fc;
        for(int s=m+1;s<=e;s++) f[s]=Math.min(f[s],f[s-1]+1);
        for(int s=e-1;s>=m;s--) f[s]=Math.min(f[s],f[s+1]+1);
        int gm=t.ground(X[m],Z[m]);
        int nT=Math.max(5,gm-1-f[m]);
        int s0=m-nT;
        if(s0<2) return null;
        for(int s=s0;s<m;s++) if(!t.dry(X[s],Z[s])) return null;
        for(int s=s0;s<m;s++) f[s]=f[m]+(int)Math.round((t.ground(X[s],Z[s])-1-f[m])*(m-s)/(double)nT);
        // Widths.
        double rc=6.5+2.5*Noise.unit(hs^5);
        double[] w=new double[steps+1];
        for(int s=s0;s<=e;s++) {
            double base=3.0+.6*Noise.value(hs^6,s/7.0,.5,0);
            w[s]=s<m?2.8:base;
            if(s>=chStart) {double u=(s-chStart+.5)/chL;w[s]=Math.max(base,rc*Math.sqrt(Math.max(0,1-(2*u-1)*(2*u-1))));}
        }
        // The column table.
        var cols=new HashMap<Long,Col>();
        for(int s=s0;s<=e;s++) {
            int r=(int)Math.ceil(w[s]);
            for(int dz=-r;dz<=r;dz++)for(int dx=-r;dx<=r;dx++) {
                double d=Math.hypot(dx,dz);if(d>w[s]) continue;
                double q=d/w[s];int x=X[s]+dx,z=Z[s]+dz;
                if(!t.dry(x,z)) continue;
                int g=t.ground(x,z);boolean cap=t.ice(x,z)>=2;
                int lo,hi;boolean trench=s<m,chamber=s>=chStart;
                if(trench) {
                    if(cap) continue;
                    lo=f[s]+(int)Math.round(1.2*q*q);hi=g+1;if(lo>g-1) continue;
                } else {
                    if(!cap) continue;
                    int airTop=g-1-ROOF;
                    if(chamber) {lo=fc-1+(int)Math.round(3*q*q);hi=airTop-(int)Math.round(4*q*q);}
                    else {lo=f[s]+(int)Math.round(1.2*q*q);hi=airTop-(int)Math.round(2*q*q);}
                }
                if(hi<lo) continue;
                var c=cols.computeIfAbsent(pack(x,z),k->new Col());
                c.lo=Math.min(c.lo,lo);c.hi=Math.max(c.hi,hi);
                if(d<c.best) {c.best=d;c.cold=!trench&&(s-m)>=.3*len;}
                c.trench=trench;c.chamber|=chamber;
            }
        }
        // The pool is a basin in the chamber's far half (half the chamber's radius across, two blocks deep at its middle, its rim one block over the
        // water); everywhere else the chamber floor is a dry shelf at least one block over the water, rising toward the walls.
        int jc=Math.min(e,chStart+(int)(chL*.6));double rp=.5*rc;
        for(var en:cols.entrySet()) {
            var c=en.getValue();if(!c.chamber||c.trench) continue;
            int x=unpackX(en.getKey()),z=unpackZ(en.getKey());
            double d=Math.hypot(x-X[jc],z-Z[jc]);
            c.lo=d<=rp?fc-1+(int)Math.round(2*(d/rp)*(d/rp)):Math.max(c.lo,fc+1);
        }
        // The union of the discs digs pits where several floors overlap: fill any column more than one block under a neighbour up to one under it
        // (a column that would then have no air is dropped), so no step of the floor is higher than a jump.
        boolean raised=true;
        for(int pass=0;raised&&pass<80;pass++) {
            raised=false;
            for(var en:cols.entrySet()) {
                var c=en.getValue();int x=unpackX(en.getKey()),z=unpackZ(en.getKey());
                for(int[] d:SIDES) {
                    var n=cols.get(pack(x+d[0],z+d[1]));
                    if(n!=null&&n.lo>c.lo+1) {c.lo=n.lo-1;raised=true;}
                }
            }
        }
        cols.values().removeIf(c->c.hi<c.lo);
        // Decor and the pool in the chamber (never in the lane along the centreline).
        for(var en:cols.entrySet()) {
            var c=en.getValue();if(!c.chamber||c.trench) continue;
            int x=unpackX(en.getKey()),z=unpackZ(en.getKey());
            double lane=Double.MAX_VALUE;for(int s=m;s<=e;s++) lane=Math.min(lane,Math.hypot(x-X[s],z-Z[s]));
            if(lane<2.2) {if(c.lo<=fc) c.waterTop=fc;continue;}
            double rh=Noise.unit(hs^7^x*0x9E3779B97F4A7C15L^z*0x632BE59BD9B4E019L);
            int room=c.hi-c.lo+1;
            if(pillarAt(hs,x,z)&&room>=3) {c.pillar=true;continue;}
            if(c.lo<=fc) {c.waterTop=fc;if(rh>.82&&room>=4) c.hang=1+(int)(Noise.unit(hs^8^x*31L^z*17L)*3);continue;}
            if(rh<.2&&room>=4) c.spike=1+(int)(Noise.unit(hs^9^x*31L^z*17L)*3);
            else if(rh>.82&&room>=4) c.hang=1+(int)(Noise.unit(hs^8^x*31L^z*17L)*3);
        }
        drain(cols);
        int[] pxs=new int[e-s0+1],pzs=new int[e-s0+1];
        for(int s=s0;s<=e;s++) {pxs[s-s0]=X[s];pzs[s-s0]=Z[s];}
        return new Body(id,edifice,vx,vz,len,pxs,pzs,m-s0,chStart-s0,cols);
    }
    /** Water must never meet air beside it: take a pool column dry while any neighbour has air at the water's level and is not itself water
     *  (a pillar is solid). Repeats until nothing changes, so a pool shrinks back to a basin its own rim holds. */
    static void drain(Map<Long,Col> cols) {
        boolean changed=true;
        while(changed) {
            changed=false;
            for(var en:cols.entrySet()) {
                var c=en.getValue();if(c.waterTop==Integer.MIN_VALUE) continue;
                int x=unpackX(en.getKey()),z=unpackZ(en.getKey());
                for(int[] d:SIDES) {
                    var n=cols.get(pack(x+d[0],z+d[1]));
                    if(n==null||n.pillar) continue;
                    boolean airThere=n.lo<=c.waterTop&&n.hi>=c.waterTop;
                    if(airThere&&n.waterTop<c.waterTop) {c.waterTop=Integer.MIN_VALUE;changed=true;break;}
                }
            }
        }
    }
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private static boolean roofed(Terrain t,int x,int z) {return t.dry(x,z)&&t.ice(x,z)>=2;}
    /** A pillar of blue ice rises from a jittered 6-block lattice (never a grid in plan: each cell's pillar is placed by its own hash). */
    private static boolean pillarAt(long hs,int x,int z) {
        int gx=Math.floorDiv(x,6),gz=Math.floorDiv(z,6);
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            long k=Noise.mix(hs^0xA11A5L^(gx+dx)*0x9E3779B97F4A7C15L^(gz+dz)*0x632BE59BD9B4E019L);
            if(Noise.unit(k)>=.8) continue;
            double cx=(gx+dx)*6+6*Noise.unit(k^1),cz=(gz+dz)*6+6*Noise.unit(k^2);
            if(Math.hypot(x+.5-cx,z+.5-cz)<=1.0+.9*Noise.unit(k^3)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------------------------------ planet

    private final PlanetModel model;private final Terrain terrain;private final List<Volcanoes.Edifice> hosts;
    /** Bodies are built one host cone at a time, on the first chunk that reaches that cone (a planet can hold dozens of hosts, and a first touch
     *  must not plan them all): each host's bodies, and every body by chunk. Ids depend on the host and the vent only, never on the build order. */
    private final Map<Integer,List<Body>> built=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long,List<Body>> byChunk=new java.util.concurrent.ConcurrentHashMap<>();
    public static FumaroleIceCaves of(PlanetModel model) {
        var held=model.derived(FumaroleIceCaves.class);return held!=null?held:model.derive(FumaroleIceCaves.class,new FumaroleIceCaves(model));
    }
    /** The edifices that can carry an ice cap with vents under it: large, young cones. */
    static List<Volcanoes.Edifice> hosts(PlanetModel model) {
        var out=new ArrayList<Volcanoes.Edifice>();
        if(model.volcanoes==null) return out;
        for(var e:model.volcanoes.edifices()) if(e.major()&&e.radius()>Volcanoes.ICE_MIN_RADIUS&&e.youth()>=.45) out.add(e);
        return out;
    }
    static double ventBox(Volcanoes.Edifice e) {return e.crater()+.1*e.radius()+3*Volcanoes.VENT_MELT+8;}
    private static boolean reaches(Volcanoes.Edifice e,int minX,int minZ) {
        double r=ventBox(e)+REACH;
        return minX+15>=e.x()-r&&minX<=e.x()+r&&minZ+15>=e.z()-r&&minZ<=e.z()+r;
    }
    /** Cheap gate: whether the chunk lies within reach of any host cone's venting zone. Builds nothing. */
    public static boolean mayTouch(PlanetModel model,int minX,int minZ) {
        for(var e:hosts(model)) if(reaches(e,minX,minZ)) return true;
        return false;
    }
    /** Test hook: a set of caves made by hand (a synthetic cone body), with no planet. */
    public static FumaroleIceCaves ofBodies(List<Body> bodies) {
        var c=new FumaroleIceCaves(null);
        for(var b:bodies) c.index(List.of(b));
        return c;
    }
    private FumaroleIceCaves(PlanetModel model) {
        this.model=model;hosts=model==null?List.of():hosts(model);terrain=model==null?null:terrainOf(model);
    }
    private void index(List<Body> made) {
        for(var b:made) for(long c:b.chunks()) byChunk.merge(c,List.of(b),(x,y)->{var l=new ArrayList<>(x);l.addAll(y);return List.copyOf(l);});
    }
    private List<Body> host(Volcanoes.Edifice e) {
        return built.computeIfAbsent(e.id(),k->{
            var made=new ArrayList<Body>();double r=ventBox(e);int perEdifice=0;
            var vents=new ArrayList<>(model.volcanoes.orifices(e,e.x()-r,e.z()-r,e.x()+r,e.z()+r));
            vents.sort(Comparator.comparingInt((Volcanoes.Orifice o)->o.x()).thenComparingInt(Volcanoes.Orifice::z));
            for(var o:vents) {
                if(perEdifice>=8) break;
                double temp=model.column(o.x(),o.z()).temperature();
                if(Volcanoes.riseOverSnowline(e.seed(),temp,o.x(),o.z())<Volcanoes.ICE_ABOVE+4) continue;
                long seed=Noise.mix(model.seed^SALT^e.seed()^o.x()*0x9E3779B97F4A7C15L^o.z()*0x632BE59BD9B4E019L);
                var body=plan(terrain,seed,e.id()*64+perEdifice,e.id(),o.x(),o.z());
                if(body==null) continue;
                boolean overlap=false;
                for(var old:made) if(old.minX<=body.maxX&&old.maxX>=body.minX&&old.minZ<=body.maxZ&&old.maxZ>=body.minZ&&old.minY<=body.maxY&&old.maxY>=body.minY) {overlap=true;break;}
                if(overlap) continue;
                made.add(body);perEdifice++;
            }
            var out=List.copyOf(made);index(out);return out;
        });
    }
    /** The planet's ground as the generator lays it: the volcano's ground under the climate's snow and ice rule, with the column's water. */
    public static Terrain terrainOf(PlanetModel model) {
        final int sea=model.config.seaLevel();
        return new Terrain() {
            @Override public int ground(int x,int z) {return model.column(x,z).top(sea);}
            @Override public boolean dry(int x,int z) {var s=model.column(x,z);return !Double.isFinite(s.water())&&!Double.isFinite(s.fallingWater());}
            @Override public int ice(int x,int z) {
                var v=model.volcanoes;if(v==null||!v.reaches(model.grid.cellAt(x,z))) return 0;
                var g=v.ground(x,z);if(g==null) return 0;
                g=v.snowCover(g,x,z,model.column(x,z).temperature());
                var cap=g.snow();return cap!=null&&cap.ice()?cap.thickness():0;
            }
        };
    }

    /** Every body of the planet. Builds every host: for reports and tests, never for generation. */
    public List<Body> bodies() {
        if(model==null) {var all=new LinkedHashSet<Body>();for(var l:byChunk.values()) all.addAll(l);return List.copyOf(all);}
        var out=new ArrayList<Body>();for(var e:hosts) out.addAll(host(e));return out;
    }
    public List<Body> nearChunk(int minX,int minZ) {
        if(model!=null) for(var e:hosts) if(reaches(e,minX,minZ)) host(e);
        var v=byChunk.get(CaveRegistry.chunk(Math.floorDiv(minX,16),Math.floorDiv(minZ,16)));return v==null?List.of():v;
    }
    public boolean touches(int minX,int minZ) {return !nearChunk(minX,minZ).isEmpty();}
    public Code code(int x,int y,int z) {return code(nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16),x,y,z);}
    public boolean claims(int x,int y,int z) {return code(x,y,z).hollow();}
    public boolean owns(int x,int y,int z) {return code(x,y,z)!=Code.KEEP;}
    public int[] hollowSpans(int x,int z) {return spans(nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16),x,z);}
    public void forEachShielded(int minX,int minZ,Shield shield) {
        var near=nearChunk(minX,minZ);if(near.isEmpty()) return;
        for(int z=minZ;z<minZ+16;z++)for(int x=minX;x<minX+16;x++)for(var b:near) {
            var c=b.cols.get(pack(x,z));if(c==null) continue;
            for(int y=c.lo-1;y<=c.hi+1;y++) shield.set(x,y,z);
        }
    }
    public interface Shield {void set(int x,int y,int z);}

    // ------------------------------------------------------------------------------------------------------------------ blocks

    /** The cave's code at a block, over the bodies near it. Hollow wins over a wall skin. */
    public static Code code(List<Body> near,int x,int y,int z) {
        Code skin=Code.KEEP;
        for(var b:near) {
            var c=code(b,x,y,z);
            if(c.hollow()||c==Code.PILLAR||c==Code.SPIKE||c==Code.HANG) return c;
            if(c!=Code.KEEP&&skin==Code.KEEP) skin=c;
        }
        return skin;
    }
    public static Code code(Body b,int x,int y,int z) {
        if(x<b.minX||x>b.maxX||z<b.minZ||z>b.maxZ||y<b.minY||y>b.maxY) return Code.KEEP;
        var c=b.cols.get(pack(x,z));
        if(c!=null) {
            if(y>=c.lo&&y<=c.hi) {
                if(c.pillar) return Code.PILLAR;
                if(c.waterTop!=Integer.MIN_VALUE&&y<=c.waterTop) return Code.WATER;
                if(c.spike>0&&y<c.lo+c.spike) return Code.SPIKE;
                if(c.hang>0&&y>c.hi-c.hang) return Code.HANG;
                return Code.AIR;
            }
            if(y==c.lo-1) return c.trench||!c.cold?Code.FLOOR_GRAVEL:Code.FLOOR_ICE;
            if(y==c.hi+1&&!c.trench) return Code.GLAZE;
            if(c.trench) return Code.KEEP;
        }
        if(c==null||!c.trench) for(int[] d:SIDES) {
            var n=b.cols.get(pack(x+d[0],z+d[1]));
            if(n!=null&&!n.trench&&y>=n.lo&&y<=n.hi) return Code.GLAZE;
        }
        return Code.KEEP;
    }
    static int[] spans(List<Body> near,int x,int z) {
        if(near.isEmpty()) return CaveRegistry.EMPTY;
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var b:near) {var c=b.cols.get(pack(x,z));if(c!=null) {lo=Math.min(lo,c.lo);hi=Math.max(hi,c.hi);}}
        if(lo>hi) return CaveRegistry.EMPTY;
        var out=new int[(hi-lo+1)*2];int n=0,start=Integer.MIN_VALUE;
        for(int y=lo;y<=hi;y++) {
            boolean h=code(near,x,y,z).hollow();
            if(h&&start==Integer.MIN_VALUE) start=y;
            if(!h&&start!=Integer.MIN_VALUE) {out[n++]=start;out[n++]=y-1;start=Integer.MIN_VALUE;}
        }
        if(start!=Integer.MIN_VALUE) {out[n++]=start;out[n++]=hi;}
        return n==0?CaveRegistry.EMPTY:Arrays.copyOf(out,n);
    }
}
