package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;

/** VOLCANOES-V2 section 2.16. The one gas field of the volcanoes: where the air over a volcano cannot be breathed, and how
 *  badly. A pure function of the model: nothing is saved, nothing is scanned a tick, nothing is flood filled.
 *
 *  <h2>Two gases</h2>
 *  <ul>
 *  <li>CARBON DIOXIDE, invisible and heavy. It pools on the floor of a crater or caldera up to {@link Pool#top()} and never
 *      above two blocks under the rim's lowest point ({@link Pool#spill()}), because a gas that reaches the lowest point of
 *      the rim runs out over it. It lies in the CLOSED hollows of a gassy edifice's flank too (Mammoth Mountain's tree kills
 *      are in such hollows), and never in a gully, whose floor always has a way down. A BREACHED crater, open down one side,
 *      holds none. Concentration {@code c = s * clamp((top - y) / 3, 0, 1)}: three blocks of weak skin on top, so the bar a
 *      player watches starts to fall before it is deadly. It is zero over water and under the ground.</li>
 *  <li>HYDROGEN SULFIDE AND SULFUR DIOXIDE, from every fumarole. A rising plume round each orifice (the top block of the
 *      sulfur chimney the generator lays): {@code .35 * exp(-d / 4)} with {@code d = hypot(dx, dz, (dy - 1) / 2.5)}, cut at
 *      {@link #HAZE_REACH} blocks, summed and capped at 1. The client draws the same plume as a yellow-white haze.</li>
 *  </ul>
 *
 *  <h2>Cost</h2>
 *  {@link #chunk} builds, once per chunk and only for chunks inside a site's reach, a few arrays and the vents within ten
 *  blocks, and keeps them in a bounded, thread safe cache: worldgen threads, path finding, spawning and the gas service
 *  all read it at once. Entries are immutable; two threads may build the same chunk at the same moment, which is harmless
 *  because the build is pure and the first insert wins. Eviction is segmented (two generations, the older dropped
 *  whole when the younger fills), so there is no lock and no linked list. A chunk outside every reach costs a hash lookup. */
public final class VolcanicGas {
    /** The concentration from which the air hurts: below it nothing happens. */
    public static final double HARM=.05;
    /** The concentration from which a mob will not walk, and from which a life is in danger within seconds. */
    public static final double DANGER=.3;
    /** Blocks past which a vent's haze is cut. */
    public static final double HAZE_REACH=10;
    /** The chunks the cache holds at most (two generations of half each), about a megabyte. */
    public static final int MAX_CHUNKS=1024;
    /** Gas in a closed flank hollow is this share as strong as the crater's. */
    static final double SEEP_SHARE=.6;
    /** Rays a crater's rim is read on, and the step along each in blocks. */
    static final int RAYS=96;static final double STEP=2;
    /** Seep rays, the reach they look to and the step along them, and the depth a hollow must have to hold gas. */
    static final int SEEP_RAYS=16;static final double SEEP_REACH=24,SEEP_STEP=2,SEEP_DEPTH=3;
    /** How far under its smoothed surroundings a column must be to be a candidate hollow at all. */
    static final double SEEP_PREFILTER=2;
    private static final int BIN=7;

    /** What the field needs to know of the ground. Heights are the finished surface's elevation. */
    public interface Terrain {
        /** The solid surface elevation at a block column. */
        double ground(int x,int z);
        /** The water surface elevation at a block column, or NaN where it holds no water. */
        double water(int x,int z);
    }

    /** One crater's pool: the rim read on {@link #RAYS} bearings, the floor, the lowest point of the rim, the top of the gas
     *  and its strength. */
    public record Pool(Volcanoes.Edifice edifice,double cx,double cz,float[] crest,double floor,double spill,double top,double strength) {
        double crest(double theta) {return crestAt(crest,theta);}
        /** Whether a block column lies inside the rim on its own bearing. */
        public boolean inside(double bx,double bz) {return insideRim(crest,cx,cz,bx,bz);}
    }
    /** The rim distance on a bearing, interpolated between the sampled rays. */
    static double crestAt(float[] crest,double theta) {
        double f=(theta/(2*Math.PI)+1)%1*crest.length;int i=(int)Math.floor(f)%crest.length;double t=f-Math.floor(f);
        return crest[i]+(crest[(i+1)%crest.length]-crest[i])*t;
    }
    static boolean insideRim(float[] crest,double cx,double cz,double bx,double bz) {
        double dx=bx-cx,dz=bz-cz;return Math.hypot(dx,dz)<crestAt(crest,Math.atan2(dz,dx));
    }
    /** An orifice's top, centre of its block. */
    public record Vent(double x,double y,double z) {}
    /** One chunk's gas, immutable: per column (z * 16 + x) the top of the gas, the surface it lies on (the ground, or the
     *  water over it), and the strength at its floor; the vents within {@link #HAZE_REACH} blocks of the chunk; and, for a
     *  chunk with vents, the ground of each column, under which the haze is zero (it does not reach through rock); and the ids
     *  of the edifices whose gas is in it ({@code owners}, VO-12: the state of an edifice scales the gas it owns). */
    public record GasChunk(float[] top,float[] floor,float[] strength,List<Vent> vents,float[] ground,int[] owners) {
        private static final int[] NO_OWNERS=new int[0];
        /** A chunk that names no owner (a hand-made one in a test or a tool). */
        public GasChunk(float[] top,float[] floor,float[] strength,List<Vent> vents,float[] ground) {
            this(top,floor,strength,vents,ground,NO_OWNERS);
        }
        public static final GasChunk EMPTY=new GasChunk(null,null,null,List.of(),null);
        public boolean empty() {return top==null&&vents.isEmpty();}
    }
    /** An edifice that matters to the field: a gassy one (pool and seeps) or one with fumaroles. */
    record Site(int index,Volcanoes.Edifice edifice,boolean gassy,double cx,double cz,double strength,double reach) {}

    /** Where an edifice's fumaroles vent: {@link Volcanoes#orifices}, or a hand-made list in a test. */
    public interface Vents {
        List<Volcanoes.Orifice> orifices(Volcanoes.Edifice e,double minX,double minZ,double maxX,double maxZ);
    }

    private final Terrain terrain;
    private final Vents volcanoes;
    private final Function<Volcanoes.Edifice,double[]> centre;
    private final List<Site> sites=new ArrayList<>();
    private final List<Volcanoes.Edifice> gassy=new ArrayList<>();
    private final Map<Long,int[]> bins=new HashMap<>();
    private final AtomicReferenceArray<Object> pools;
    private final AtomicReferenceArray<float[]> crests;
    private static final Object NO_POOL=new Object();

    /** The field of a finished planet model: the ground is its finished columns, the water its water surface. */
    public static VolcanicGas of(PlanetModel model) {return model.volcanicGas();}

    VolcanicGas(PlanetModel model) {
        this(model.volcanoes::orifices,model.volcanoes.edifices(),model.volcanoes::craterCentre,new Terrain() {
            @Override public double ground(int x,int z) {return model.column(x,z).height();}
            @Override public double water(int x,int z) {
                var s=model.column(x,z);return Double.isFinite(s.water())&&s.water()>s.height()?s.water():Double.NaN;
            }
        });
    }

    /** The field over a hand-made world, for tests: {@code volcanoes} may be null when no fumarole is wanted. */
    public VolcanicGas(Vents volcanoes,List<Volcanoes.Edifice> edifices,Function<Volcanoes.Edifice,double[]> centre,Terrain terrain) {
        this.volcanoes=volcanoes;this.centre=centre;this.terrain=terrain;
        var chosen=new boolean[edifices.size()];
        boolean any=false;
        for(int i=0;i<chosen.length;i++) if(gassy(edifices.get(i))) {chosen[i]=true;any=true;}
        if(!any&&!edifices.isEmpty()) {
            // So that /volcano nearest gas always answers: the youngest edifice with a crater that could hold gas.
            int best=-1;
            for(int i=0;i<chosen.length;i++) {
                var e=edifices.get(i);
                if(!bearsCrater(e)) continue;
                if(best<0||e.youth()>edifices.get(best).youth()) best=i;
            }
            if(best>=0) chosen[best]=true;
        }
        int n=0;
        for(int i=0;i<chosen.length;i++) {
            var e=edifices.get(i);
            boolean venting=volcanoes!=null&&e.youth()>=.45&&e.major();
            if(!chosen[i]&&!venting) continue;
            double[] c=centre.apply(e);
            double offset=Math.hypot(c[0]-e.x(),c[1]-e.z());
            double reach=Math.max(chosen[i]?.5*e.radius()+SEEP_REACH+4+.12*e.radius():0,offset+e.crater()*1.55+8);
            reach=Math.max(reach,offset+e.crater()+.25*e.radius()+HAZE_REACH+2*13+4);
            sites.add(new Site(n++,e,chosen[i],c[0],c[1],strengthOf(e),reach));
            if(chosen[i]) gassy.add(e);
        }
        pools=new AtomicReferenceArray<>(sites.size());
        crests=new AtomicReferenceArray<>(sites.size());
        var building=new HashMap<Long,List<Integer>>();
        for(var site:sites) {
            double cx=site.edifice().x(),cz=site.edifice().z(),r=site.reach()+Math.hypot(site.cx()-cx,site.cz()-cz);
            for(int bz=(int)Math.floor((cz-r)/(1<<BIN));bz<=(int)Math.floor((cz+r)/(1<<BIN));bz++)
                for(int bx=(int)Math.floor((cx-r)/(1<<BIN));bx<=(int)Math.floor((cx+r)/(1<<BIN));bx++)
                    building.computeIfAbsent(key(bx,bz),k->new ArrayList<>()).add(site.index());
        }
        building.forEach((k,v)->bins.put(k,v.stream().mapToInt(Integer::intValue).toArray()));
    }

    private static long key(int a,int b) {return ((long)a<<32)^(b&0xFFFFFFFFL);}

    // ------------------------------------------------------------------------------------------------------------------
    // Which edifices, and how strong.

    /** Whether an edifice carries a crater that could hold gas at all: not breached, not plugged, not worn away. */
    static boolean bearsCrater(Volcanoes.Edifice e) {
        if(!e.major()||e.crater()<=0) return false;
        int s=e.summit();
        return s==Volcanoes.OPEN||s==Volcanoes.PIT||s==Volcanoes.LAKE_CONE||s==Volcanoes.RESURGENT||e.lake()&&s!=Volcanoes.BREACHED;
    }
    /** Section 2.16, pure per edifice: a caldera at g under .5, a stratovolcano with an open or lake summit at .35, a shield
     *  with a pit crater at .25, all youth .3 or more; never a breached crater, which drains out the breach. */
    public static boolean gassy(Volcanoes.Edifice e) {
        if(e.youth()<.3||e.summit()==Volcanoes.BREACHED||e.crater()<=0) return false;
        double g=Noise.unit(e.seed()^0x6A5L);
        return switch(e.kind()) {
            case CALDERA -> g<.5;
            case STRATO -> (e.summit()==Volcanoes.OPEN||e.lake())&&g<.35;
            case SHIELD -> e.summit()==Volcanoes.PIT&&g<.25;
            default -> false;
        };
    }
    /** The strength of an edifice's gas, .4 to 1. */
    public static double strengthOf(Volcanoes.Edifice e) {return .4+.6*Noise.unit(e.seed()^0x6A6L);}

    /** Edifices the field treats as gassy, fallback included. */
    public List<Volcanoes.Edifice> gassyEdifices() {return List.copyOf(gassy);}

    // ------------------------------------------------------------------------------------------------------------------
    // Pools.

    /** The pool of a gassy edifice, or null where its crater holds none (too shallow, or the rim spills it away). Computed
     *  once from the finished ground; two threads may compute it at once and get the same answer. */
    public Pool pool(Volcanoes.Edifice e) {
        for(var site:sites) if(site.edifice()==e) return poolOf(site);
        return null;
    }
    /** Every pool the planet holds, built now. */
    public List<Pool> pools() {
        var out=new ArrayList<Pool>();
        for(var site:sites) if(site.gassy()) {var p=poolOf(site);if(p!=null) out.add(p);}
        return out;
    }
    private Pool poolOf(Site site) {
        if(!site.gassy()) return null;
        Object held=pools.get(site.index());
        if(held==null) {
            Pool built=buildPool(site);
            Object value=built==null?NO_POOL:built;
            held=pools.compareAndSet(site.index(),null,value)?value:pools.get(site.index());
        }
        return held==NO_POOL?null:(Pool)held;
    }
    /** The rim of a gassy edifice's crater on {@link #RAYS} bearings: the pool's when it has one, else read the same way. The
     *  seeps stay out of it, so that no gas lies above the pool's top inside a crater. */
    private float[] rimOf(Site site) {
        var p=poolOf(site);
        if(p!=null) return p.crest();
        float[] held=crests.get(site.index());
        if(held==null) {
            var e=site.edifice();
            double cx=site.cx(),cz=site.cz(),rc=e.crater(),reach=rc*1.55+8;
            float[] crest=new float[RAYS];
            for(int k=0;k<RAYS;k++) {
                double a=2*Math.PI*k/RAYS,ca=Math.cos(a),sa=Math.sin(a),best=Double.NEGATIVE_INFINITY,at=reach;
                for(double r=rc*.4;r<=reach;r+=STEP) {
                    double g=terrain.ground((int)Math.floor(cx+ca*r),(int)Math.floor(cz+sa*r));
                    if(r>=rc*.55&&g>best) {best=g;at=r;}
                }
                crest[k]=(float)at;
            }
            held=crests.compareAndSet(site.index(),null,crest)?crest:crests.get(site.index());
        }
        return held;
    }
    private double surface(int x,int z) {
        double g=terrain.ground(x,z),w=terrain.water(x,z);
        return Double.isFinite(w)&&w>g?w:g;
    }
    private Pool buildPool(Site site) {
        var e=site.edifice();
        double cx=site.cx(),cz=site.cz(),rc=e.crater(),reach=rc*1.55+8;
        float[] crest=new float[RAYS];double spill=Double.POSITIVE_INFINITY,floor=Double.POSITIVE_INFINITY;
        for(int k=0;k<RAYS;k++) {
            double a=2*Math.PI*k/RAYS,ca=Math.cos(a),sa=Math.sin(a);
            double best=Double.NEGATIVE_INFINITY,at=reach;
            for(double r=0;r<=reach;r+=STEP) {
                int x=(int)Math.floor(cx+ca*r),z=(int)Math.floor(cz+sa*r);
                if(r<rc*.55) floor=Math.min(floor,surface(x,z));
                else if(r>=rc*.4) {double g=terrain.ground(x,z);if(g>best) {best=g;at=r;}}
            }
            crest[k]=(float)at;spill=Math.min(spill,best);
        }
        if(!Double.isFinite(floor)||!Double.isFinite(spill)) return null;
        double s=site.strength();
        double top=Math.min(floor+Noise.clamp(3+9*s,3,12),spill-2);
        // A pool under a metre deep is no pool: the rim has a notch in it and the gas runs out.
        if(top-floor<1) return null;
        return new Pool(e,cx,cz,crest,floor,spill,top,s);
    }

    // ------------------------------------------------------------------------------------------------------------------
    // Seeps: closed hollows of a gassy flank.

    /** The spill height of a column: the minimum over {@link #SEEP_RAYS} bearings of the highest ground met along the ray out
     *  to {@link #SEEP_REACH} blocks, the column's own surface included. A gully or any open channel has a ray that runs
     *  downhill without rising, so its spill is its own surface. */
    public double spillHeight(int x,int z) {return spill(x,z,Double.NEGATIVE_INFINITY);}
    /** The same, but giving up as soon as the answer is known to be under {@code here + depth}: the cheap way to refuse a
     *  gully, since its downhill ray usually comes among the first. Then the value returned is only an upper bound. */
    private double spill(int x,int z,double depth) {
        double here=terrain.ground(x,z),spill=Double.POSITIVE_INFINITY;
        for(int k=0;k<SEEP_RAYS;k++) {
            double a=2*Math.PI*k/SEEP_RAYS,ca=Math.cos(a),sa=Math.sin(a),high=here;
            for(double r=SEEP_STEP;r<=SEEP_REACH;r+=SEEP_STEP) {
                double g=terrain.ground((int)Math.floor(x+.5+ca*r),(int)Math.floor(z+.5+sa*r));
                if(g>high) {high=g;if(high>=spill) break;}
            }
            spill=Math.min(spill,high);
            if(spill-here<depth) return spill;
        }
        return spill;
    }
    /** The cheap test before the rays: is this column well under its 24-block surroundings? Four points first, which a
     *  slope or a ridge passes at once; the other four only for the few that fail. */
    private boolean pit(int x,int z,double here) {
        double sum=0;
        int[][] ring={{1,0},{-1,0},{0,1},{0,-1},{1,1},{-1,1},{1,-1},{-1,-1}};
        for(int i=0;i<ring.length;i++) {
            double d=i<4?SEEP_REACH:SEEP_REACH*Math.sqrt(.5);
            sum+=terrain.ground((int)Math.floor(x+.5+ring[i][0]*d),(int)Math.floor(z+.5+ring[i][1]*d));
            if(i==3) {if(here>=sum/4-SEEP_PREFILTER) return false;}
        }
        return here<sum/8-SEEP_PREFILTER;
    }

    // ------------------------------------------------------------------------------------------------------------------
    // Chunks.

    private record Generations(ConcurrentHashMap<Long,GasChunk> young,ConcurrentHashMap<Long,GasChunk> old) {}
    private final AtomicReference<Generations> cache=new AtomicReference<>(new Generations(new ConcurrentHashMap<>(),new ConcurrentHashMap<>()));
    /** Entries held now, for tests: at most {@link #MAX_CHUNKS} plus what racing threads add before a rotation. */
    public int cached() {var g=cache.get();return g.young().size()+g.old().size();}

    /** Whether any site's reach touches this chunk: the cheap rejection every query makes first. */
    public boolean touches(int cx,int cz) {
        int[] a=bins.get(key(cx>>(BIN-4),cz>>(BIN-4)));
        if(a==null) return false;
        double minX=cx*16.0,minZ=cz*16.0;
        for(int i:a) {
            var s=sites.get(i);var e=s.edifice();
            double dx=Math.max(Math.max(minX-e.x(),e.x()-(minX+16)),0),dz=Math.max(Math.max(minZ-e.z(),e.z()-(minZ+16)),0);
            double r=s.reach()+Math.hypot(s.cx()-e.x(),s.cz()-e.z());
            if(dx*dx+dz*dz<=r*r) return true;
        }
        return false;
    }

    /** The gas of one chunk, from the cache or built. Same result whoever asks and in whatever order. */
    public GasChunk chunk(int cx,int cz) {
        if(!touches(cx,cz)) return GasChunk.EMPTY;
        long k=key(cx,cz);
        var g=cache.get();
        GasChunk found=g.young().get(k);
        if(found!=null) return found;
        found=g.old().get(k);
        if(found==null) {
            GasChunk built=build(cx,cz);
            found=g.young().putIfAbsent(k,built);
            if(found==null) found=built;
        } else g.young().putIfAbsent(k,found);
        // Rotation: when the younger generation fills, it becomes the older and the older is dropped whole.
        if(g.young().size()>=MAX_CHUNKS/2) cache.compareAndSet(g,new Generations(new ConcurrentHashMap<>(),g.young()));
        return found;
    }

    /** Every listed chunk's gas, keyed "cx,cz", asked in the order given. A test and report helper. */
    public Map<String,GasChunk> chunks(List<int[]> keys) {
        var out=new HashMap<String,GasChunk>();
        for(var k:keys) out.put(k[0]+","+k[1],chunk(k[0],k[1]));
        return out;
    }

    private GasChunk build(int cx,int cz) {
        int minX=cx*16,minZ=cz*16;
        int[] a=bins.get(key(cx>>(BIN-4),cz>>(BIN-4)));
        float[] top=null,floor=null,strength=null;
        var vents=new ArrayList<Vent>();
        var owners=new java.util.TreeSet<Integer>();
        if(a==null) return GasChunk.EMPTY;
        for(int i:a) {
            var site=sites.get(i);var e=site.edifice();
            int ventsBefore=vents.size();
            boolean gave=false;
            if(site.gassy()) {
                double dx=Math.max(Math.max(minX-site.cx(),site.cx()-(minX+16)),0),dz=Math.max(Math.max(minZ-site.cz(),site.cz()-(minZ+16)),0);
                var pool=poolOf(site);
                double poolR=pool==null?0:rimMax(pool)+2;
                boolean nearPool=pool!=null&&dx*dx+dz*dz<=poolR*poolR;
                double ex=Math.max(Math.max(minX-e.x(),e.x()-(minX+16)),0),ez=Math.max(Math.max(minZ-e.z(),e.z()-(minZ+16)),0);
                double seepR=.5*e.radius();
                boolean nearSeep=ex*ex+ez*ez<=seepR*seepR;
                float[] rim=nearSeep?rimOf(site):null;
                if(nearPool||nearSeep) {
                    for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                        int bx=minX+x,bz=minZ+z,idx=z*16+x;
                        double g=terrain.ground(bx,bz),w=terrain.water(bx,bz);
                        double standing=Double.isFinite(w)&&w>g?w:g;
                        double t=Double.NEGATIVE_INFINITY,s=0;
                        if(nearPool&&pool.inside(bx+.5,bz+.5)&&g<pool.top()) {t=pool.top();s=pool.strength();}
                        if(t==Double.NEGATIVE_INFINITY&&nearSeep&&!insideRim(rim,site.cx(),site.cz(),bx+.5,bz+.5)&&Math.hypot(bx+.5-e.x(),bz+.5-e.z())<=seepR
                                &&!(Double.isFinite(w)&&w>g)&&pit(bx,bz,g)) {
                            if(spill(bx,bz,SEEP_DEPTH)-g>=SEEP_DEPTH) {t=spillHeight(bx,bz)-1;s=site.strength()*SEEP_SHARE;}
                        }
                        if(t==Double.NEGATIVE_INFINITY) continue;
                        if(top==null) {
                            top=new float[256];floor=new float[256];strength=new float[256];
                            java.util.Arrays.fill(top,Float.NEGATIVE_INFINITY);
                        }
                        if(t>top[idx]) {top[idx]=(float)t;floor[idx]=(float)standing;strength[idx]=(float)s;gave=true;}
                    }
                }
            }
            if(volcanoes!=null&&e.youth()>=.45&&e.major()) {
                for(var o:volcanoes.orifices(e,minX-HAZE_REACH,minZ-HAZE_REACH,minX+15+HAZE_REACH,minZ+15+HAZE_REACH))
                    vents.add(new Vent(o.x()+.5,terrain.ground(o.x(),o.z())+o.chimney(),o.z()+.5));
            }
            if(gave||vents.size()>ventsBefore) owners.add(e.id());
        }
        if(top==null&&vents.isEmpty()) return GasChunk.EMPTY;
        float[] ground=null;
        if(!vents.isEmpty()) {
            ground=new float[256];
            for(int z=0;z<16;z++) for(int x=0;x<16;x++) ground[z*16+x]=(float)terrain.ground(minX+x,minZ+z);
        }
        return new GasChunk(top,floor,strength,List.copyOf(vents),ground,owners.stream().mapToInt(Integer::intValue).toArray());
    }
    private static double rimMax(Pool p) {double m=0;for(float c:p.crest()) m=Math.max(m,c);return m;}

    // ------------------------------------------------------------------------------------------------------------------
    // Queries.

    /** The carbon dioxide at a point: {@code s * clamp((top - y) / 3, 0, 1)}, zero above the top, under the ground and under
     *  water. {@code y} is a height in blocks (a player's eyes are a double). */
    public double co2(int x,double y,int z) {return co2(chunk(Math.floorDiv(x,16),Math.floorDiv(z,16)),x,y,z);}
    /** The same from a chunk already in hand (the service holds one per player and re-reads it every few ticks). */
    public static double co2(GasChunk c,int x,double y,int z) {
        if(c.top()==null) return 0;
        int idx=Math.floorMod(z,16)*16+Math.floorMod(x,16);
        double top=c.top()[idx];
        if(y>=top||y<c.floor()[idx]) return 0;
        return c.strength()[idx]*Noise.clamp((top-y)/3,0,1);
    }
    /** The sulfur gases at a point, from the vents near the chunk. */
    public double haze(int x,double y,int z) {return haze(chunk(Math.floorDiv(x,16),Math.floorDiv(z,16)),x,y,z);}
    public static double haze(GasChunk c,int x,double y,int z) {
        if(c.vents().isEmpty()) return 0;
        // The haze rises from an orifice and does not reach through rock: none under the column's ground.
        if(c.ground()!=null&&y<c.ground()[Math.floorMod(z,16)*16+Math.floorMod(x,16)]) return 0;
        double sum=0;
        for(var v:c.vents()) {
            double d=Math.sqrt(sq(x+.5-v.x())+sq(z+.5-v.z())+sq((y-v.y()-1)/2.5));
            if(d<HAZE_REACH) sum+=.35*Math.exp(-d/4);
            if(sum>=1) return 1;
        }
        return Math.min(1,sum);
    }
    /** The concentration a lungful holds: both gases, capped at 1. */
    public double concentration(int x,double y,int z) {return concentration(chunk(Math.floorDiv(x,16),Math.floorDiv(z,16)),x,y,z);}
    public static double concentration(GasChunk c,int x,double y,int z) {return Math.min(1,co2(c,x,y,z)+haze(c,x,y,z));}

    private static double sq(double v) {return v*v;}
}
