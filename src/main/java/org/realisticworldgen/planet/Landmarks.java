package org.realisticworldgen.planet;

import java.util.*;

/** Deterministic field-driven landmark placement: density, separation, suitability and an O(1) column query.
 * This batch carries raise-only relief forms. Cut forms (canyons) and water wonders belong to the river and
 * lake systems, which own the downstream grades a cut floor would have to honour. */
public final class Landmarks {
    public enum Form { TERRAIN, BLOCK }
    /** Declaration order is placement order, and stamps must stay disjoint, so the large and rare forms are
     * declared first. Otherwise the small dense kinds blanket every suitable cell before a massif can fit. */
    public enum Kind {
        // radius m, spacing m, base relief m, minimum rock hardness, marine, form
        MASSIF(520,7000,74,.60,false,Form.TERRAIN), SHIELD(600,9000,44,.60,false,Form.TERRAIN),
        VOLCANO(300,5200,92,.60,false,Form.TERRAIN), CALDERA(340,8000,38,.60,false,Form.TERRAIN),
        INSELBERG(240,2600,58,.78,false,Form.TERRAIN),
        // A tilted resistant bed: gentle dip slope one way, steep scarp the other. Wants layered rock with
        // enough tilt to expose an edge, which is what the sandstone and sedimentary provinces describe.
        CUESTA(255,3100,42,.34,false,Form.TERRAIN),
        MESA(190,1500,34,.60,false,Form.TERRAIN),
        // Limestone towers survive where warm rain dissolves everything around them, so they want the
        // carbonate province and real moisture — the one landform here that prefers a wet climate.
        KARST_TOWER(92,850,64,.45,false,Form.TERRAIN),
        BUTTE(72,900,26,.60,false,Form.TERRAIN), TOR(46,420,12,.78,false,Form.TERRAIN),
        // A slender spire left where a joint-bounded block resisted everything around it.
        PINNACLE(26,480,30,.76,false,Form.TERRAIN),
        // A field of slender columns is one site that stamps many blocks, never many tiny sites.
        HOODOO_FIELD(84,1400,0,.52,false,Form.BLOCK),
        // A stack is the one marine form meant to stand out of the water, so it is exempt from the depth cap.
        SEA_STACK(30,700,26,.65,true,Form.TERRAIN),
        GUYOT(420,5600,40,.70,true,Form.TERRAIN), SEAMOUNT(360,4200,44,.70,true,Form.TERRAIN);
        public final double radius,spacing,relief,hardness;
        public final boolean marine;
        public final Form form;
        Kind(double radius,double spacing,double relief,double hardness,boolean marine,Form form) {
            this.radius=radius;this.spacing=spacing;this.relief=relief;this.hardness=hardness;
            this.marine=marine;this.form=form;
        }
    }
    public record Site(Kind kind,int cell,double x,double z,double radius,double relief) {}
    private static final Kind[] KINDS=Kind.values();
    /** How far a radial form's radius is stretched at most by its lobing field (R240). */
    static final double LOBING=.35;
    /** A queried column rounds to a cell centre up to sqrt(2)/2 cells away, so the stamp must carry that margin
     * or a column inside a footprint can read an unstamped cell. This margin is the bound; do not remove it. */
    private static final double ROUND_MARGIN=Math.sqrt(2)/2;
    private final PlanetGrid grid;
    private final List<Site> sites;
    private final int[] cover;
    private final long seed;
    public Landmarks(long seed,PlanetGrid grid,Drainage drainage,LakeGraph lakes,Geology geology,RiverNetwork rivers,
                     OceanFloor oceanFloor,float[] height,float[] moisture,float[] uplift,float[] continental,
                     float[] age,float[] relief,Orogens orogens) {
        this.grid=grid;this.seed=seed;int count=grid.count;cover=new int[count];
        double cellWidth=grid.config.cellWidth();
        // The sea floor the sampler renders, not the coarse value: the bathymetric remap raises deep plains,
        // so a cone sized against the coarse depth would breach the surface.
        var floor=new float[count];
        for(int i=0;i<count;i++)
            floor[i]=(float)(height[i]+oceanFloor.relief(grid.face(i),grid.u(i),grid.v(i),height[i]));
        // Landmarks keep clear of surface water entirely: a raised form beside a solved channel grade would
        // fight the bed and bank assignment that follows it in the sampler.
        int[] waterDistance=waterDistance(grid,drainage,lakes,rivers,height);
        var accepted=new ArrayList<Site>();var index=new SiteIndex(cellWidth);
        for(Kind kind:KINDS) {
            // A landmark must fit between the rivers of its own preset: on fine grids the whole footprint has
            // to clear the channel network, so the form scales down rather than failing to place at all.
            double kindRadius=Math.min(kind.radius,cellWidth*2.4);
            double radiusCells=kindRadius/cellWidth;
            // The footprint itself must clear surface water; the channel bed and bank assignment that runs
            // after the landmark fold overrides anything closer, so no extra margin is needed here.
            int clearance=Math.max(1,(int)Math.ceil(radiusCells));
            var candidates=new ArrayList<double[]>();
            for(int i=0;i<count;i++) {
                // Marine forms live below the surface, where the river and lake clearance rule does not apply.
                if(!kind.marine&&waterDistance[i]<=clearance) continue;
                double fit=fit(kind,i,geology,continental,height,floor,moisture,uplift,age,relief,grid.config.seaLevel());
                // R240: a massif's high ground is built by Orogens, peaks and all. A stamped form there is a round
                // dome on a horn, and its relief cap cannot see the peaks the sampler adds above the coarse height,
                // so it overshot the ceiling into a flat disc. Land forms stay on the foothills and the plains.
                if(!kind.marine&&orogens!=null) fit*=1-Noise.smooth(Noise.clamp((orogens.envelope(i)-.1)/.16,0,1));
                if(fit<=0) continue;
                candidates.add(new double[]{fit*(.7+.6*Noise.unit(seed^i*6491L+kind.ordinal()*97L)),i});
            }
            candidates.sort((a,b)->a[0]!=b[0]?Double.compare(b[0],a[0]):Double.compare(a[1],b[1]));
            for(var candidate:candidates) {
                int i=(int)candidate[1];
                double x=grid.x(i)+.62*(Noise.unit(seed^i*1237L)-.5),z=grid.z(i)+.62*(Noise.unit(seed^i*7717L)-.5);
                double siteRadius=kindRadius*(.72+.56*Noise.unit(seed^i*3931L));
                boolean free=index.clear(x,z,siteRadius,kind);
                assert free==linearClear(accepted,x,z,siteRadius,kind,cellWidth)
                        : "Spatial index disagreed with an exhaustive separation scan at "+x+","+z+" for "+kind;
                if(!free) continue;
                double siteRelief=kind.relief*(.65+.7*Noise.unit(seed^i*5153L))
                        *(.6+.8*Noise.clamp((geology.province(i).hardness-.5)/.44,0,1));
                // A submarine cone must never breach the surface: cap its summit well below the waterline.
                // Cap against the shallowest floor anywhere under the footprint, not just the centre cell,
                // or a cone rooted in deep water can still surface where its flank crosses a rise.
                if(kind==Kind.SEA_STACK) {
                    // Sized against the deepest floor under the footprint so the whole tower clears the
                    // waterline, not just the column above its own centre cell.
                    float deepest=floor[i];int span=(int)Math.ceil(siteRadius/cellWidth)+1;
                    for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++)
                        deepest=Math.min(deepest,floor[grid.index(grid.face(i),grid.x(i)+dx,grid.z(i)+dz)]);
                    siteRelief=grid.config.seaLevel()-deepest+8+10*Noise.unit(seed^i*2609L);
                } else if(kind.marine) {
                    float shallowest=floor[i];int span=(int)Math.ceil(siteRadius/cellWidth)+1;
                    for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++)
                        shallowest=Math.max(shallowest,floor[grid.index(grid.face(i),grid.x(i)+dx,grid.z(i)+dz)]);
                    siteRelief=Math.min(siteRelief,grid.config.seaLevel()-shallowest-10);
                } else if(kind.form==Form.TERRAIN) {
                    // A land form needs the same courtesy the marine forms already get, against the ceiling
                    // instead of the waterline. Without it the terrain clamp guillotines any summit that
                    // overshoots into a perfectly flat disc — a decapitated volcano — and the massif,
                    // volcano and inselberg all topped out at exactly MAX_TERRAIN_Y for that reason.
                    // Measured against the highest ground under the whole footprint, not the centre cell,
                    // because a cone rooted on a slope breaches first where its flank crosses the high side.
                    float highest=height[i];int span=(int)Math.ceil(siteRadius/cellWidth)+1;
                    for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++)
                        highest=Math.max(highest,height[grid.index(grid.face(i),grid.x(i)+dx,grid.z(i)+dz)]);
                    // The margin is the same headroom the terrain budget reserves: snow layers, a summit
                    // tree and player building still have somewhere to go above the highest natural block.
                    siteRelief=Math.min(siteRelief,PlanetModel.MAX_TERRAIN_Y-20-highest);
                }
                // Block forms carry no terrain relief by design, so the minimum only applies to deformers.
                if(kind.form==Form.TERRAIN&&siteRelief<6) continue;
                var site=new Site(kind,i,x,z,siteRadius,siteRelief);
                accepted.add(site);index.add(site);stamp(site,accepted.size(),cellWidth);
            }
        }
        sites=List.copyOf(accepted);
    }
    /** STAMPS, not just footprints, must be disjoint: the cover plane holds one index per cell, so two sites
     * whose stamped squares overlap would let the later one answer for a column inside the earlier footprint. */
    /** The exhaustive check the spatial index replaces. Retained as the oracle behind an assertion, because
     *  "the buckets are wide enough" is a claim about every pair on the planet and deserves to be executed
     *  rather than reasoned about once; enable assertions to run it. */
    private static boolean linearClear(List<Site> accepted,double x,double z,double radius,Kind kind,double cellWidth) {
        for(var other:accepted) {
            double separation=Math.hypot(x-other.x(),z-other.z())*cellWidth;
            if(separation<radius+other.radius()+2*stampMargin(cellWidth)) return false;
            if(other.kind()==kind&&separation<kind.spacing) return false;
        }
        return true;
    }
    /** Separation checks bucketed by the widest interaction any pair of landmarks can have.
     *
     *  Scanning every site accepted so far was the single largest cost in building a planet — 29.9 s of a
     *  36 s VERY_LARGE construction — because it is quadratic: a sea-stack candidate list is hundreds of
     *  thousands of ocean cells and the accepted list grows past three thousand sites. With a bucket at least
     *  as wide as the largest possible conflict distance, a candidate need only examine its own bucket and
     *  the eight around it, and the answer is identical rather than approximate: two points closer than the
     *  bucket width cannot land more than one bucket apart on either axis, so no conflicting pair is missed. */
    private static final class SiteIndex {
        private final double bucket,cellWidth;
        private final java.util.HashMap<Long,List<Site>> buckets=new java.util.HashMap<>();
        SiteIndex(double cellWidth) {
            this.cellWidth=cellWidth;
            double widest=0;
            for(Kind kind:KINDS) widest=Math.max(widest,
                    Math.max(kind.spacing,2*Math.min(kind.radius,cellWidth*2.4)*1.28+2*stampMargin(cellWidth)));
            bucket=widest;
        }
        private long bucketOf(double coordinate) {return (long)Math.floor(coordinate*cellWidth/bucket);}
        private static long key(long bx,long bz) {return (bx<<32)^(bz&0xffffffffL);}
        void add(Site site) {
            buckets.computeIfAbsent(key(bucketOf(site.x()),bucketOf(site.z())),k->new ArrayList<>()).add(site);
        }
        boolean clear(double x,double z,double radius,Kind kind) {
            // Offset the integer bucket coordinates, never the position: nudging the position by a bucket
            // width and re-flooring is at the mercy of rounding and can silently land in the wrong bucket,
            // which would drop a genuine conflict and let two landmarks overlap.
            long bx=bucketOf(x),bz=bucketOf(z);
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                var near=buckets.get(key(bx+dx,bz+dz));
                if(near==null) continue;
                for(var other:near) {
                    double separation=Math.hypot(x-other.x(),z-other.z())*cellWidth;
                    if(separation<radius+other.radius()+2*stampMargin(cellWidth)) return false;
                    if(other.kind()==kind&&separation<kind.spacing) return false;
                }
            }
            return true;
        }
    }
    /** Upper bound on how far a stamp reaches past its own radius: ceil() can add almost a whole cell, and the
     * stamp adds one more for safety, so the bound is radius + (ROUND_MARGIN + 2) cells. */
    private static double stampMargin(double cellWidth) {return (ROUND_MARGIN+2)*cellWidth;}
    private void stamp(Site site,int index,double cellWidth) {
        int reach=(int)Math.ceil(site.radius()/cellWidth+ROUND_MARGIN)+1;
        int face=grid.face(site.cell()),cx=grid.x(site.cell()),cz=grid.z(site.cell());
        for(int dz=-reach;dz<=reach;dz++) for(int dx=-reach;dx<=reach;dx++) cover[grid.index(face,cx+dx,cz+dz)]=index;
    }
    private static double fit(Kind kind,int cell,Geology geology,float[] continental,float[] height,float[] floor,
                              float[] moisture,float[] uplift,float[] age,float[] relief,int seaLevel) {
        double elevation=height[cell]-seaLevel;
        if(kind==Kind.SEA_STACK) {
            // Wave-cut remnants stand just offshore in shallow water, on rock hard enough to survive.
            double depth=seaLevel-floor[cell];
            return depth<5||depth>26||geology.province(cell).hardness<kind.hardness?0
                    :(1-Noise.clamp((depth-5)/21,0,1))*Noise.clamp(relief[cell]/30,0,1);
        }
        if(kind.marine) {
            double depth=seaLevel-floor[cell];
            if(depth<30||continental[cell]>.42) return 0;
            // Volcanic seafloor highs follow hotspot uplift; a guyot is one old enough to have been planed flat.
            double hot=Noise.clamp((uplift[cell]-6)/50,0,1)*Noise.clamp((depth-30)/40,0,1);
            double old=Noise.clamp((age[cell]-.45)/.35,0,1);
            return kind==Kind.GUYOT?hot*old:hot*(1-old);
        }
        if(elevation<18||geology.province(cell).hardness<kind.hardness) return 0;
        return switch(kind) {
            // Caprock tablelands want drier resistant uplands that are not already mountainous.
            case MESA,BUTTE->elevation>230||relief[cell]>85||moisture[cell]>.70?0
                    :(1-Noise.clamp(relief[cell]/85,0,1))*(1-Noise.clamp(moisture[cell]/.70,0,1))*Noise.clamp(elevation/60,0,1);
            // Isolated resistant knobs rise from comparatively low-relief ground, not from inside a range.
            case INSELBERG->elevation>170||relief[cell]>60?0
                    :(1-Noise.clamp(relief[cell]/60,0,1))*Noise.clamp(.35+uplift[cell]/25,0,1);
            case TOR->elevation<45||relief[cell]<12?0:Noise.clamp(relief[cell]/60,0,1);
            // A spire needs the same resistant rock as a tor but standing ground with real relief to be left
            // behind by, so it asks for more of both and appears far less often.
            // Gated on elevation 70 and relief 28 this placed three spires on an entire LARGE planet, which is
            // not rare, it is absent — a form nobody encounters may as well not exist. Relaxed to standing
            // ground with moderate relief, which is where a joint-bounded spire actually survives.
            case PINNACLE->elevation<50||relief[cell]<18?0:Noise.clamp((relief[cell]-18)/50,0,1);
            // Tower karst is dissolution country: the carbonate province, warm wet air, and ground that has
            // not already been carved into mountains.
            case KARST_TOWER->geology.province(cell)!=Geology.Province.CARBONATE||moisture[cell]<.55||relief[cell]>70?0
                    :Noise.clamp((moisture[cell]-.55)/.35,0,1)*(1-Noise.clamp(relief[cell]/70,0,1))
                            *Noise.clamp(elevation/40,0,1);
            // An escarpment needs layered rock that has been tilted, so it follows uplift on sedimentary
            // ground rather than the hardest rock on the planet.
            case CUESTA->{
                var rock=geology.province(cell);
                yield rock!=Geology.Province.SANDSTONE&&rock!=Geology.Province.SEDIMENTARY?0
                        :Noise.clamp((uplift[cell]-4)/30,0,1)*(1-Noise.clamp(relief[cell]/70,0,1))
                                *Noise.clamp(elevation/35,0,1);
            }
            // Columns survive where weathering picks apart soft rock under a resistant cap, in dry country.
            case HOODOO_FIELD->moisture[cell]>.5||relief[cell]>55?0
                    :(1-Noise.clamp(moisture[cell]/.5,0,1))*Noise.clamp(elevation/50,0,1);
            // Broad massifs belong in actively uplifted belts that already carry relief.
            case MASSIF->uplift[cell]<20?0:Noise.clamp((uplift[cell]-20)/60,0,1)*Noise.clamp(relief[cell]/40,0,1);
            // Volcanic land is young, uplifting crust rather than the VOLCANIC province, which classifies
            // oceanic crust and so is almost never continental.
            case VOLCANO->age[cell]>.55||uplift[cell]<15?0
                    :Noise.clamp((uplift[cell]-15)/50,0,1)*(1-Noise.clamp(age[cell]/.55,0,1));
            case SHIELD->age[cell]>.5||uplift[cell]<8||relief[cell]>34?0
                    :(1-Noise.clamp(relief[cell]/34,0,1))*Noise.clamp((uplift[cell]-8)/40,0,1);
            // A caldera marks a collapsed centre: volcanic ground that is no longer strongly uplifting.
            case CALDERA->age[cell]>.65||uplift[cell]<6||uplift[cell]>34?0
                    :Noise.clamp(age[cell]/.65,0,1)*(1-Noise.clamp(uplift[cell]/34,0,1));
            case SEAMOUNT,GUYOT,SEA_STACK->0;
        };
    }
    /** Cell distance to the nearest surface water, capped: candidates only need a bounded clearance. */
    private static int[] waterDistance(PlanetGrid grid,Drainage drainage,LakeGraph lakes,RiverNetwork rivers,float[] height) {
        int count=grid.count,cap=12;int[] distance=new int[count];Arrays.fill(distance,cap);
        var frontier=new ArrayDeque<Integer>();
        for(int i=0;i<count;i++)
            if(height[i]<=grid.config.seaLevel()||lakes.lake(i)>=0||rivers.contains(i)
                    ||drainage.downstream(i)>=0&&rivers.contains(drainage.downstream(i))) {distance[i]=0;frontier.add(i);}
        while(!frontier.isEmpty()) {
            int i=frontier.remove();if(distance[i]>=cap) continue;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int j=grid.neighbor(i,dx,dz);
                if(distance[j]>distance[i]+1) {distance[j]=distance[i]+1;frontier.add(j);}
            }
        }
        return distance;
    }
    public List<Site> sites() {return sites;}
    public int count(Kind kind) {int n=0;for(var site:sites) if(site.kind()==kind) n++;return n;}
    public Site site(int cell) {int index=cover[cell];return index==0?null:sites.get(index-1);}
    /** True where the point (grid coordinates gx,gz) lies inside the landform itself: r&lt;1 of the site that covers this cell, for ANY form
     *  (a block form's columns, a terrain form's displacement and a hoodoo field all stop at r=1). {@link #site} is the padded square stamp
     *  and covers a fifth of the planet, so it is not a footprint. Pure: no noise, no allocation. */
    public boolean inFootprint(int cell,double gx,double gz) {
        int index=cover[cell];if(index==0) return false;
        var site=sites.get(index-1);
        return Math.hypot(gx-site.x(),gz-site.z())*grid.config.cellWidth()/site.radius()<1;
    }
    /** Height in blocks of a free-standing rock column at this block position, or 0 where none stands.
     * Block forms deform nothing, so they cannot disturb the height field, water or any terrain invariant. */
    public int column(int cell,double gx,double gz,int blockX,int blockZ) {
        int index=cover[cell];if(index==0) return 0;
        var site=sites.get(index-1);
        if(site.kind().form!=Form.BLOCK) return 0;
        // index() wraps the stamp lookup, but the footprint distance and 3x3 block
        // draw also need the same image. Reproject from integral blocks even far from home.
        if(grid.config.topology()==PlanetConfig.Topology.WRAPPED) {
            int x=grid.wrapBlock(blockX),z=grid.wrapBlock(blockZ);
            if(x!=blockX||z!=blockZ) {
                blockX=x;blockZ=z;
                var at=grid.facePoint(x,z);
                gx=(at.u()+1)*grid.n*.5-.5;
                gz=(at.v()+1)*grid.n*.5-.5;
            }
        }
        double r=Math.hypot(gx-site.x(),gz-site.z())*grid.config.cellWidth()/site.radius();
        if(r>=1) return 0;
        // One hash per 3x3 block cell keeps columns separated and stops them merging into a wall.
        long site3=Noise.mix(seed^0x40D0D0L^(((long)Math.floorDiv(blockX,3))<<32)^(Math.floorDiv(blockZ,3)&0xffffffffL));
        double density=(1-Noise.smooth(Noise.clamp((r-.35)/.65,0,1)))*.42;
        if((site3>>>11)*0x1.0p-53>=density) return 0;
        return 3+(int)((site3>>>5&0x1f)*.28);
    }
    // A whole stack uses one profile. Keep a land contact on the original rule rather
    // than switching profile at the waterline partway across a headland.
    double[] stackCrowns(PlanetModel model) {
        var crowns=new double[sites.size()];
        int sea=grid.config.seaLevel();
        site: for(int i=0;i<sites.size();i++) {
            var s=sites.get(i);
            if(s.kind()!=Kind.SEA_STACK) continue;
            int face=grid.face(s.cell());
            double floor=model.stackFloor(face,s.x(),s.z());
            // Ignore grounded centers and stacks already short before erosion.
            if(floor>=sea-.5||floor+s.relief()<sea+18.5) continue;
            double edge=s.radius()/grid.config.cellWidth();
            for(int j=0;j<16;j++) {
                double a=j*Math.PI/8;
                if(model.stackFloor(face,s.x()+edge*Math.cos(a),s.z()+edge*Math.sin(a))>=sea-.5)
                    continue site;
            }
            // Reuse the original height variate. Leave a few blocks of headroom
            // for eroded or off-center summits without ever lifting them.
            crowns[i]=12+6*Noise.unit(seed^s.cell()*2609L);
        }
        return crowns;
    }
    // Wave weathering above the waterline, after the erosion shared with the
    // surrounding bed. Leave the original rock in place below the envelope.
    double waveCut(int cell,double gx,double gz,double h,double[] crowns) {
        int index=cover[cell]-1;
        if(index<0||crowns[index]==0) return h;
        var s=sites.get(index);
        double dx=gx-s.x(),dz=gz-s.z();
        double r=Math.hypot(dx,dz)*grid.config.cellWidth()/s.radius();
        if(r>=.85) return h;
        r=lobed(r,lobeSeed(s),dx,dz,grid.config.cellWidth()/(s.radius()*.55));
        if(r>=.85) return h;
        double sea=grid.config.seaLevel();
        double t=r/.85;
        double target=sea+crowns[index]*(1-t*Math.sqrt(t));
        if(h<=target) return h;
        double lift=s.relief()*stackWeight(r);
        return Math.max(target,h-lift);
    }
    private long lobeSeed(Site site) {
        return seed^0x10BEDL^(long)(site.x()*4096)*31L^(long)(site.z()*4096);
    }
    private static double lobed(double r,long lobeSeed,double dx,double dz,double scale) {
        return r*(1+LOBING*(1+Noise.value(lobeSeed,dx*scale,0,dz*scale))*.5);
    }
    private static double stackWeight(double r) {
        return pow(1-Noise.smooth(Noise.clamp((r-.3)/.55,0,1)),.5);
    }
    /** Raise-only relief, exactly zero at and beyond the footprint edge so the surface stays continuous. */
    public double displacement(int cell,double gx,double gz) {
        int index=cover[cell];if(index==0) return 0;
        var site=sites.get(index-1);
        if(site.kind().form!=Form.TERRAIN) return 0;
        double dx=gx-site.x(),dz=gz-site.z();
        double r=Math.hypot(dx,dz)*grid.config.cellWidth()/site.radius();
        if(r>=1) return 0;
        // A cuesta is the one asymmetric form here, so it needs a direction as well as a distance: the strike
        // is fixed per site from its own hash, the dip slope climbs gently on one side and the scarp drops on
        // the other. Everything else is radial and ignores this.
        if(site.kind()==Kind.CUESTA) {
            double strike=2*Math.PI*Noise.unit(grid.config.side()*31L^(long)(site.x()*8191)^(long)(site.z()*131071));
            double across=r==0?0:(dx*Math.cos(strike)+dz*Math.sin(strike))/Math.hypot(dx,dz)*r;
            // Rises across the dip slope to a crest just past centre, then falls away over a short scarp.
            double dip=Noise.smooth(Noise.clamp((across+.85)/1.05,0,1));
            double scarp=1-Noise.smooth(Noise.clamp((across-.2)/.3,0,1));
            // Taper to nothing at the footprint edge so the surface stays continuous, as every form must.
            return site.relief()*dip*scarp*(1-Noise.smooth(Noise.clamp((r-.72)/.28,0,1)));
        }
        // R240: no landform is a circle. A radius read straight off the distance made every dome, cone and tower a
        // perfect disc in plan and a semicircle in profile. The radius is stretched by a smooth field over the
        // footprint, measured from the site so it carries no planet-scale coordinate, and only ever STRETCHED,
        // so a form shrinks into lobes and embayments but never reaches past its stamp or its rim.
        long lobeSeed=lobeSeed(site);
        double scale=grid.config.cellWidth()/(site.radius()*.55);
        r=lobed(r,lobeSeed,dx,dz,scale);
        if(r>=1) return 0;
        return site.relief()*switch(site.kind()) {
            // A flat cap that plunges over a short flank, with the talus dying out inside the footprint.
            case MESA,BUTTE->pow(1-Noise.smooth(Noise.clamp((r-.52)/.34,0,1)),.42);
            case INSELBERG->pow(1-Noise.smooth(Noise.clamp(r/.92,0,1)),1.25);
            case TOR->pow(1-Noise.smooth(Noise.clamp(r/.85,0,1)),.55);
            // Near-vertical for most of its height, then a short talus skirt: a spire, not a cone.
            case PINNACLE->pow(1-Noise.smooth(Noise.clamp((r-.34)/.5,0,1)),.38);
            // Tower karst stands with undercut, almost vertical walls above a flat plain, which is what makes
            // it read as a tower rather than a hill: the wall is held to the outer tenth of the footprint.
            case KARST_TOWER->pow(1-Noise.smooth(Noise.clamp((r-.68)/.3,0,1)),.3);
            // Handled above, where it can see direction as well as distance. Listed rather than folded into a
            // default so that adding a kind is a compile error here instead of a silently flat landform.
            case CUESTA->0;
            // A broad swell with subsidiary shoulders rather than a single peak.
            // Shoulders from a field rather than from concentric rings, which drew the massif as a target.
            case MASSIF->pow(1-Noise.smooth(Noise.clamp(r/.98,0,1)),.85)*(.82+.18*Noise.value(lobeSeed+1,dx*scale*1.7,0,dz*scale*1.7));
            case VOLCANO,SEAMOUNT->pow(1-Noise.smooth(Noise.clamp(r/.95,0,1)),1.7);
            // Near-vertical sided remnant: a steep tower rather than a cone.
            case SEA_STACK->stackWeight(r);
            case SHIELD->pow(1-Noise.smooth(Noise.clamp(r/.99,0,1)),2.4);
            // Flat drowned summit planed off at the old wave base, then a steep flank.
            case GUYOT->pow(1-Noise.smooth(Noise.clamp((r-.42)/.5,0,1)),.4);
            // A raised rim ring: the interior stays near the original ground, so the crater is real relief
            // rather than a cut, and no terrain is lowered anywhere.
            case CALDERA->{
                double rim=1-Noise.smooth(Noise.clamp(Math.abs(r-.62)/.3,0,1));
                yield rim*(1-Noise.smooth(Noise.clamp((r-.86)/.14,0,1)));
            }
            case HOODOO_FIELD->0;
        };
    }
    /** A falloff raised to a power, its base held at zero or over: {@link Noise#smooth} overshoots one by an ulp just
     *  short of one, so one minus it is a hair under zero there, and a fractional power of that is NaN -- a column the
     *  sampler gave no height at all (found by R385's slip-face measurement at LARGE -43048.33 70789.32). */
    private static double pow(double base,double exponent) {return Math.pow(Math.max(0,base),exponent);}
}
