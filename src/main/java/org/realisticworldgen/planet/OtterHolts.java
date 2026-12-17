package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** R365, from play: "beaver dams and otter furrows or whatever should be findable with locate". THE HOLTS AND SLIDES A
 *  WORLD STARTS WITH.
 *
 *  An otter keeps a holt under a bank and wears a slide down it to the water; the animals make both at runtime
 *  ({@code HoltGoal}, {@code SlideGoal}), so none existed anywhere a locator could point to. These are the families that
 *  were already there: on a traced reach in the otter's water -- unfrozen, wooded, wet enough to carry the wood
 *  ({@link #WET}) -- a bank that stands {@link #BANK_LEAST} to {@link #BANK_MOST} blocks over the water beside it, the
 *  holt cut into it at the waterline looking out over the water, and the slide worn down its top to the edge.
 *
 *  Nothing here touches water: the holt replaces a block of the bank with water beside it, and a holt is a block the
 *  fluid engine does not enter; the slide is laid on dry ground. Worked out on the model's own columns, so every chunk
 *  a slide crosses lays the same one. */
public final class OtterHolts {
    /** The otter's water: unfrozen, and this wet (R365's wooded banks). */
    public static final double WET=.34;
    /** The least flow a reach carries to be a river an otter fishes. */
    public static final double FLOW_LEAST=1.0;
    /** How high over the water the bank stands: high enough for earth over the holt, low enough to slide down. */
    public static final int BANK_LEAST=2,BANK_MOST=6;
    /** How far across the channel the bank is looked for, how long the slide runs up the bank, and how steeply. */
    public static final int ACROSS=10,SLIDE=4,SLIDE_STEP=2;
    /** The least distance between two holts, and the share of the reaches that could hold one that do. */
    public static final double SPACING=220,KEEP=.5;
    private static final int BIN=64;
    private static final long SALT=0x0772_E4A1L;

    /** One holt: the bank column it is cut into and the height it is cut at (the water's own top block beside it), the
     *  way it looks (toward the water), and the slide: the columns from the bank's edge inland, each with the way down. */
    public record Holt(int id,int x,int y,int z,int faceX,int faceZ,int bankTop,int[] slideX,int[] slideZ) {
        public int slideLength() {return slideX.length;}
        public String note() {
            return String.format(Locale.ROOT,"a holt in a bank %d blocks over the water, with a slide %d blocks long",bankTop-y,slideX.length);
        }
    }
    public record Candidate(int id,int from,double x,double z,double downX,double downZ,long seed) {}

    private final PlanetModel model;
    private final List<Candidate> candidates;
    private final Map<Long,int[]> bins=new HashMap<>();
    private final Map<Integer,Optional<Holt>> laid=new ConcurrentHashMap<>();

    public static OtterHolts of(PlanetModel model) {return model.otterHolts();}

    OtterHolts(PlanetModel model) {
        this.model=model;
        var grid=model.grid;var rivers=model.rivers;int sea=model.config.seaLevel();
        record Draw(int from,double x,double z,double dx,double dz,long seed,double rank) {}
        var draws=new ArrayList<Draw>();
        for(int i=0;i<grid.count;i++) {
            if(!rivers.contains(i)) continue;
            if(model.drainage.accumulation(i)<FLOW_LEAST) continue;
            if(model.temperature(i)<=Freezing.MOVING_WATER||model.moisture(i)<WET||model.height(i)<=sea+2) continue;
            if(rivers.waterfall(i)!=null||rivers.nearFall(i)) continue;
            long seed=Noise.mix(model.seed^SALT^(long)i*0x9E3779B97F4A7C15L);
            if(Noise.unit(seed)>=KEEP) continue;
            int face=grid.face(i);double t=.25+.5*Noise.unit(seed^1);
            var p=rivers.point(i,t);var a=rivers.point(i,Math.max(0,t-.05));var b=rivers.point(i,Math.min(1,t+.05));
            double[] P=grid.block(face,p.x(),p.z()),A=grid.block(face,a.x(),a.z()),B=grid.block(face,b.x(),b.z());
            double dx=B[0]-A[0],dz=B[1]-A[1],len=Math.hypot(dx,dz);
            if(len<1e-6) continue;
            draws.add(new Draw(i,P[0],P[1],dx/len,dz/len,seed,Noise.unit(seed^2)));
        }
        draws.sort(Comparator.comparingDouble(Draw::rank));
        var kept=new ArrayList<Candidate>();var near=new HashMap<Long,List<Candidate>>();int cell=(int)Math.ceil(SPACING);
        for(var d:draws) {
            int bx=(int)Math.floor(d.x()/cell),bz=(int)Math.floor(d.z()/cell);
            boolean clear=true;
            for(int oz=-1;oz<=1&&clear;oz++) for(int ox=-1;ox<=1&&clear;ox++)
                for(var o:near.getOrDefault(BeaverColonies.key(bx+ox,bz+oz),List.of()))
                    if(Math.hypot(o.x()-d.x(),o.z()-d.z())<SPACING) {clear=false;break;}
            if(!clear) continue;
            var c=new Candidate(kept.size(),d.from(),d.x(),d.z(),d.dx(),d.dz(),d.seed());
            kept.add(c);near.computeIfAbsent(BeaverColonies.key(bx,bz),k->new ArrayList<>()).add(c);
        }
        candidates=List.copyOf(kept);
        var building=new HashMap<Long,List<Integer>>();int reach=ACROSS+SLIDE+2;
        for(var c:candidates) {
            int x=(int)Math.floor(c.x()),z=(int)Math.floor(c.z());
            for(int bz=Math.floorDiv(z-reach,BIN);bz<=Math.floorDiv(z+reach,BIN);bz++)
                for(int bx=Math.floorDiv(x-reach,BIN);bx<=Math.floorDiv(x+reach,BIN);bx++)
                    building.computeIfAbsent(BeaverColonies.key(bx,bz),k->new ArrayList<>()).add(c.id());
        }
        for(var e:building.entrySet()) bins.put(e.getKey(),e.getValue().stream().mapToInt(Integer::intValue).toArray());
    }

    public List<Candidate> candidates() {return candidates;}
    public boolean touches(int minX,int minZ) {
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(minZ+15,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(minX+15,BIN);bx++) if(bins.containsKey(BeaverColonies.key(bx,bz))) return true;
        return false;
    }
    /** Every holt whose bank or slide can fall in the rectangle, inclusive. */
    public List<Holt> near(int minX,int minZ,int maxX,int maxZ) {
        List<Holt> out=null;var seen=new HashSet<Integer>();
        for(int bz=Math.floorDiv(minZ,BIN);bz<=Math.floorDiv(maxZ,BIN);bz++)
            for(int bx=Math.floorDiv(minX,BIN);bx<=Math.floorDiv(maxX,BIN);bx++) {
                int[] ids=bins.get(BeaverColonies.key(bx,bz));
                if(ids==null) continue;
                for(int id:ids) {
                    if(!seen.add(id)) continue;
                    var h=holt(candidates.get(id)).orElse(null);
                    if(h==null) continue;
                    boolean in=h.x()>=minX&&h.x()<=maxX&&h.z()>=minZ&&h.z()<=maxZ;
                    for(int k=0;k<h.slideLength()&&!in;k++) in=h.slideX()[k]>=minX&&h.slideX()[k]<=maxX&&h.slideZ()[k]>=minZ&&h.slideZ()[k]<=maxZ;
                    if(!in) continue;
                    if(out==null) out=new ArrayList<>();
                    out.add(h);
                }
            }
        return out==null?List.of():out;
    }
    public Optional<Holt> holt(Candidate c) {return laid.computeIfAbsent(c.id(),id->layout(c));}

    private Optional<Holt> layout(Candidate c) {
        int px=(int)Math.floor(c.x()),pz=(int)Math.floor(c.z());
        // Across the flow, snapped to an axis: a holt looks straight out over the water.
        int ax,az;
        if(Math.abs(c.downX())>=Math.abs(c.downZ())) {ax=0;az=1;} else {ax=1;az=0;}
        int first=Noise.unit(c.seed()^3)<.5?1:-1;
        for(int side:new int[]{first,-first}) {
            int wx=Integer.MIN_VALUE,wz=0,wtop=Integer.MIN_VALUE;
            for(int k=0;k<=ACROSS;k++) {
                int x=px+ax*side*k,z=pz+az*side*k;
                var s=model.column(x,z);
                // Water, open or under an overhang: the river's bank is undercut, and water standing under the ground's
                // own lip is still the river, not a bank a holt can be cut into -- the world smoke found the first holt
                // laid over just such a pocket.
                if(Double.isFinite(s.water())) {wx=x;wz=z;wtop=(int)Math.floor(s.water());continue;}
                if(wtop==Integer.MIN_VALUE) break;   // dry before any water: not a bank of this channel
                int bank=BeaverColonies.ground(s);
                if(bank-wtop<BANK_LEAST||bank-wtop>BANK_MOST) break;
                if(model.column(x,z).temperature()<=Freezing.MOVING_WATER) break;
                // Earth behind the holt as well as over it: the bank one column further in stands over the waterline.
                var inland=model.column(x+ax*side,z+az*side);
                if(BeaverColonies.ground(inland)<=wtop||Double.isFinite(inland.water())) break;
                // THE SLIDE: up the bank from its edge, as far as the bank rises gently.
                var sx=new ArrayList<Integer>();var sz=new ArrayList<Integer>();
                sx.add(x);sz.add(z);int prev=bank;
                for(int i=1;i<SLIDE;i++) {
                    int cx=x+ax*side*i,cz=z+az*side*i;
                    var t=model.column(cx,cz);
                    if(Double.isFinite(t.water())) break;
                    int g=BeaverColonies.ground(t);
                    if(g<prev||g-prev>SLIDE_STEP) break;
                    sx.add(cx);sz.add(cz);prev=g;
                }
                return Optional.of(new Holt(c.id(),x,wtop,z,wx-x,wz-z,bank,
                        sx.stream().mapToInt(Integer::intValue).toArray(),sz.stream().mapToInt(Integer::intValue).toArray()));
            }
        }
        return Optional.empty();
    }
}
