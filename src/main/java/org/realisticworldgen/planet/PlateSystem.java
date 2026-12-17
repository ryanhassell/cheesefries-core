package org.realisticworldgen.planet;

import java.util.*;

/** Moving crustal plates and continuous weighted boundary deformation. */
public final class PlateSystem {
    public enum Boundary { CONVERGENT, DIVERGENT, TRANSFORM, PASSIVE }
    /** Weight product below which a cell counts as plate interior rather than as part of a boundary. */
    private static final double PASSIVE_BLEND=.08;
    public record Plate(int id,long seed,Vec3 center,Vec3 motion,boolean continental,double age,double thickness) {}
    public record Edge(int a,int b,Boundary type,double convergence,double shear) {}
    /** {@code relief} carries the named structural landforms this boundary geometry builds; they are applied to the
     *  mapped elevation, not to the potential, because their sizes are metres of ground. */
    public record Field(double potential,int plate,Boundary boundary,double age,double continental,double uplift,int structuralEdge,
                        TectonicLandforms.Relief relief) {}
    private final PlanetConfig config;
    private final List<Plate> plates;
    /** The table behind {@link #plates}: the ages of the continental plates are fitted after the rest of the system stands, and the
     *  list is a read-only view of this array, so the fit is complete before the constructor ends and every reader sees it. */
    private final Plate[] plateTable;
    private final List<Edge> edges;
    private final double influence;
    private final long seed;
    private final double spacing;
    private final int[][] pairIndex;
    /** One edifice of a hotspot chain: {@code age} 0 sits over the plume, 4 has ridden furthest downstream. */
    public record Hotspot(Vec3 centre,double radius,double height,int chain,int age) {}
    /** Volcanoes per hotspot track, and how many of the oldest one's radii its plume head spreads over. */
    private static final int CHAIN=5;
    /** The least planet surface that carries a full set of hotspot chains: a planet 32 km on a side, a quarter of MEDIUM's
     *  surface. CUBE's six 16 km faces are half as much again and come out at one major volcano per 35 km2 of land with
     *  every chain, as MEDIUM and WRAPPED do; SMALL, a sixteenth of MEDIUM, stood one on every 5 km2. */
    private static final double HOTSPOT_AREA=32_768.0*32_768.0;
    /** Hotspots in each chain on this planet, youngest first ({@link #CHAIN}, fewer on a planet smaller than MEDIUM). */
    private final int chainLength;
    private static final double PLUME_HEAD_SPREAD=9;
    private final List<Hotspot> hotspots;
    private final List<Plate> continentalCores;
    /** R478. How many of a planet's plates are continental, drawn per seed from this range and then met exactly.
     *
     *  <p>The range is the measured spread of what the presets that were NOT the complaint already produce: over
     *  three seeds, 48 to 96 plates took between 16.7% and 25.0% of themselves continental, and a uniform draw
     *  over .18 to .27 has the same mean and very nearly the same spread. So a planet still varies as much from
     *  seed to seed as it did -- MEDIUM, LARGE and VERY_LARGE keep the character they were tuned against -- and
     *  what changes is that SMALL now varies over the same range instead of a lower and much wider one.
     *
     *  <p>This is a share of PLATES, and the share of surface AREA that comes out of it runs a point or two
     *  higher: the measured planets sit near 22% of their surface on continental crust. Earth is nearer a third,
     *  and raising these two numbers together is how this model would be moved toward it -- deliberately, with
     *  the invariance already in place, and measured on every preset at once rather than discovered on one. */
    private static final double CONTINENTAL_SHARE_LOW=.18,CONTINENTAL_SHARE_HIGH=.27;
    private final TectonicLandforms landforms;
    public PlateSystem(long seed,PlanetConfig config) {
        this.config=config;this.seed=seed;spacing=Math.sqrt((config.topology()==PlanetConfig.Topology.CUBE?12.0:4.0)/config.plates());
        var random=new SplittableRandom(seed);
        var list=new ArrayList<Plate>();
        for(int i=0;i<config.plates();i++) {
            Vec3 best=null; double bestDistance=-1;
            // Farthest of a small candidate set avoids both clumping and an artificial regular tiling.
            for(int trial=0;trial<16;trial++) {
                Vec3 c=config.topology()==PlanetConfig.Topology.CUBE ? randomVector(random) :
                        new Vec3(random.nextDouble(-1,1),0,random.nextDouble(-1,1));
                double d=4;
                for(Plate p:list) d=Math.min(d,distanceSquared(c,p.center));
                if(d>bestDistance) { best=c;bestDistance=d; }
            }
            boolean outerOcean=config.topology()==PlanetConfig.Topology.BOUNDED&&Math.max(Math.abs(best.x()),Math.abs(best.z()))>.82;
            boolean continental=random.nextDouble()<(outerOcean?0:.50);
            double age=random.nextDouble(0,1);
            list.add(new Plate(i,random.nextLong(),best,randomVector(random).scale(random.nextDouble(.2,1)),
                    continental,age,continental ? random.nextDouble(30,65) : random.nextDouble(5,12)));
        }
        // Continental assemblies contain several plates. Distinct assemblies retain
        // intervening oceanic crust instead of percolating into one random land bridge.
        var candidates=list.stream().filter(p->config.topology()!=PlanetConfig.Topology.BOUNDED||
                Math.max(Math.abs(p.center.x()),Math.abs(p.center.z()))<.79).toList();
        var cores=new ArrayList<Plate>();int assemblies=Math.min(candidates.size(),Math.max(2,config.plates()/12+1));
        for(int k=0;k<assemblies;k++) {
            Plate best=null;double score=-1;
            for(var p:candidates) {
                double distance=cores.isEmpty()?Noise.unit(p.seed+503):Double.POSITIVE_INFINITY;
                for(var core:cores)distance=Math.min(distance,distanceSquared(p.center,core.center));
                distance*=.85+.3*Noise.unit(p.seed+509);
                if(distance>score) {score=distance;best=p;}
            }
            cores.add(best);
        }
        continentalCores=List.copyOf(cores);
        // R478. How much of the crust is continental is a TARGET, and the geometry below decides which plates meet
        // it rather than how many.
        //
        // It used to be whatever a fixed catchment happened to select: a plate was continental if it lay within
        // about one plate spacing of an assembly core, was not caught between two of them, and was inside the
        // bounded planet's |x|,|z|<.84 continental box. Two of those three are sized in plate spacings and the
        // third is not, so the share they select is not a share at all -- it falls with the plate count. Measured
        // over 64 seeds, 32 plates took 17.5% of themselves continental where 48 to 96 took 21.5 to 22.5%,
        // because `plates/12+1` rounds 32/12 down to two assemblies and because the farthest-point placement
        // pushes proportionally more plates outside that fixed box when there are fewer of them (59.1% inside at
        // 32 plates against 65.3% at 96).
        //
        // Worse than the bias was the VARIANCE it left. The share was an accident of the seed at every preset --
        // seed 847 gave a 32-plate planet 4 continental plates and 59% volcanic land, seed 12 gave the same
        // preset 8 and 35%, and a 96-plate planet at seed 99 took 16 and classified 46.6% of its land VOLCANIC,
        // worse than either. Geology.classify carries no length scale, and VOLCANIC is its first clause
        // (continental<.3), so it takes the ground before CARBONATE (>.42) or CRATON (>.65) can -- and the rock a
        // player digs through, the limestone under the karst, the caves, the cave rivers and the springs all
        // followed the lottery.
        //
        // So every clause that was here is still here, and each one still means what it meant -- an assembly is
        // the plates nearest a core, a corridor of ocean is kept between two assemblies, a bounded planet keeps
        // its ocean rim -- but they now RANK the plates instead of admitting them, and the assemblies grow
        // together until the target is met. What varies from planet to planet is the target itself and which
        // ground the ranking reaches, not how much crust there is.
        double target=CONTINENTAL_SHARE_LOW+(CONTINENTAL_SHARE_HIGH-CONTINENTAL_SHARE_LOW)*Noise.unit(seed+541);
        record Ranked(int plate,double reach) {}
        var ranked=new ArrayList<Ranked>();
        for(var p:list) {
            double first=Double.POSITIVE_INFINITY,second=first;Plate core=cores.getFirst();
            for(var c:cores) {
                double distance=Math.sqrt(distanceSquared(p.center,c.center));
                if(distance<first) {second=first;first=distance;core=c;} else second=Math.min(second,distance);
            }
            // A plate caught between two assemblies joins neither: that corridor of oceanic crust is what keeps
            // distinct assemblies from percolating into one land bridge, and no target may eat it.
            if(!(second-first>spacing*.32)) continue;
            if(config.topology()==PlanetConfig.Topology.BOUNDED&&Math.max(Math.abs(p.center.x()),Math.abs(p.center.z()))>=.84) continue;
            // The old admission test was first<radius. Ranking by first/radius and taking the target's worth is
            // the same test with the threshold solved for instead of assumed, so a core's own jittered radius
            // still decides which of two assemblies grows first and by how much.
            ranked.add(new Ranked(p.id,first/(spacing*(.84+.27*Noise.unit(core.seed+521)))));
        }
        ranked.sort(Comparator.comparingDouble(Ranked::reach).thenComparingInt(Ranked::plate));
        int wanted=Math.min(ranked.size(),Math.max(2,(int)Math.round(list.size()*target)));
        var isContinental=new boolean[list.size()];
        for(int k=0;k<wanted;k++) isContinental[ranked.get(k).plate()]=true;
        for(int i=0;i<list.size();i++) {
            var p=list.get(i);boolean continental=isContinental[p.id];
            list.set(i,new Plate(p.id,p.seed,p.center,p.motion,continental,p.age,
                    continental?30+35*Noise.unit(p.seed+523):5+7*Noise.unit(p.seed+523)));
        }
        // Ensure usable continental crust even at the minimum supported plate count.
        for(int c=(int)list.stream().filter(Plate::continental).count();c<2;c++) {
            Plate chosen=list.stream().filter(p->!p.continental).min(Comparator.comparingDouble(p->Math.hypot(p.center.x(),p.center.z()))).orElseThrow();
            list.set(chosen.id,new Plate(chosen.id,chosen.seed,chosen.center,chosen.motion,true,chosen.age,48));
        }
        plateTable=list.toArray(new Plate[0]);plates=Collections.unmodifiableList(Arrays.asList(plateTable));
        influence=(config.topology()==PlanetConfig.Topology.CUBE ? 2.4 : .65)/config.plates();
        pairIndex=new int[plates.size()][plates.size()];
        var edgeList=new ArrayList<Edge>();
        for(int i=0;i<plates.size();i++) for(int j=i+1;j<plates.size();j++) {
            Plate a=plates.get(i),b=plates.get(j);
            double dx=delta(b.center.x()-a.center.x()),dz=delta(b.center.z()-a.center.z());
            Vec3 normal=config.topology()==PlanetConfig.Topology.CUBE ? b.center.add(a.center.scale(-1)).normalized() :
                    new Vec3(dx,0,dz).normalized();
            Vec3 midpoint=a.center.add(b.center);
            Vec3 va=config.topology()==PlanetConfig.Topology.CUBE ? a.motion.cross(midpoint.normalized()) : a.motion;
            Vec3 vb=config.topology()==PlanetConfig.Topology.CUBE ? b.motion.cross(midpoint.normalized()) : b.motion;
            Vec3 relative=va.add(vb.scale(-1));
            double convergence=relative.dot(normal);
            double shear=Math.sqrt(Math.max(0,relative.dot(relative)-convergence*convergence));
            pairIndex[i][j]=pairIndex[j][i]=edgeList.size();edgeList.add(new Edge(i,j,classify(convergence,shear),convergence,shear));
        }
        edges=List.copyOf(edgeList);
        var chains=new ArrayList<Hotspot>();
        // R440. A plume is a few hundred kilometres of mantle whatever the planet's size, and every chain it builds is a line of
        // volcanoes a player should have to go and find; so a planet under HOTSPOT_AREA carries fewer chains, in proportion to
        // its surface, and shorter ones, in proportion to its side (at least the plume's edifice and one older). SMALL held
        // four chains of five on a 16 km planet: ten shields, a major edifice on every 5 km2 of its land.
        double share=areaShare(config);
        var hot=new ArrayList<Plate>();
        for(var plate:plates) if(!plate.continental&&Noise.unit(plate.seed+193)<.30) hot.add(plate);
        if(share<1&&!hot.isEmpty()) {
            int keep=Math.max(1,(int)(hot.size()*share));
            hot.sort(java.util.Comparator.comparingDouble(q->Noise.unit(q.seed+193)));
            var kept=new java.util.HashSet<>(hot.subList(0,keep));
            hot.removeIf(q->!kept.contains(q));
        }
        chainLength=share>=1?CHAIN:Math.max(2,(int)(CHAIN*Math.sqrt(share)));
        for(var plate:hot) {
            Vec3 motion=config.topology()==PlanetConfig.Topology.CUBE?plate.motion.cross(plate.center).normalized():new Vec3(plate.motion.x(),0,plate.motion.z()).normalized();
            for(int age=0;age<chainLength;age++) {
                Vec3 centre=plate.center.add(motion.scale(-spacing*(age*.105-.1)));
                if(config.topology()==PlanetConfig.Topology.CUBE)centre=centre.normalized();
                chains.add(new Hotspot(centre,spacing*(.045+age*.006),285-age*28,plate.id,age));
            }
        }
        hotspots=List.copyOf(chains);
        levelAges(cores);
        landforms=new TectonicLandforms(seed,config,this);
    }
    /** pkg/agefair. THE AGE OF THE CONTINENTAL CRUST, which {@link Geology#classify} reads at two bars: carbonate past .52 and craton past .63.
     *
     *  <p>It used to be a plate's own lottery ticket, {@code nextDouble(0,1)}, and a planet's old ground was whatever its handful of
     *  continental plates happened to draw. The mean was right and the same on every preset (over 61 seeds the land past .63 averaged
     *  20.5, 21.1, 21.6 and 21.2% on SMALL, MEDIUM, LARGE and VERY_LARGE), so it was no bias; the spread was the plate count's: the standard
     *  deviation of that share fell from 10.6 points on SMALL's six or seven continental plates to 6.7 on VERY_LARGE's nineteen, and one
     *  SMALL planet in four had under 10% of its land past .63 (seed 847: 1.5%) with nothing for the karst and ore plans to stand on.
     *
     *  <p>Old crust is not drawn, it is what is LEFT. A craton is the nucleus an assembly of continents grew round, stable because
     *  nothing has reworked it since; the crust that accreted later, farther out, and was folded and thrust and rifted, is younger. So the
     *  continental plates are ordered by how interior they are (their distance from their assembly's core, in that assembly's own
     *  radius, a little jittered per plate so no assembly's very middle plate is guaranteed to be the oldest), and the ages are laid
     *  down along that order, oldest at the core. What the planet's seed chooses is how MUCH of its land is old, the way R478's seed
     *  chooses how much of its crust is continental: a share of land past .63 between {@link #OLD_LOW} and {@link #OLD_HIGH} (the
     *  measured spread of the big presets, whose plate counts average the draw out), and past .52 by a further {@link #GAP_LOW} to
     *  {@link #GAP_HIGH}. Then the geometry meets it: the spectrum, a straight line from the oldest plate's age to the youngest's over
     *  the order weighted by the land each plate holds, is fitted against a coarse sampling of the planet's own age field, which is
     *  linear in the plates' ages (see {@link Trace}), until the land past each bar is the share the seed asked for. A 6-plate SMALL
     *  and a 19-plate VERY_LARGE therefore draw their shares from the same distribution; which plates are old, how they lie and how the
     *  oceanic neighbours blend in at the coast is geometry.
     *
     *  <p>Oceanic plates keep the age they were dealt: it sets the sea floor's depth, and the continental fit already counts the coast
     *  they blend into. The potential, and so the shoreline, does not depend on any continental plate's age, which is why this can run
     *  before the landforms are built and without a second pass. */
    static final double OLD_LOW=.12,OLD_HIGH=.35,GAP_LOW=.04,GAP_HIGH=.15;
    private static final int AGE_SAMPLES=48,AGE_CUBE_SAMPLES=32;
    private void levelAges(List<Plate> cores) {
        var continental=new ArrayList<Plate>();
        for(var p:plateTable) if(p.continental) continental.add(p);
        if(continental.isEmpty()) return;
        double old=OLD_LOW+(OLD_HIGH-OLD_LOW)*Noise.unit(seed+557),
                past52=old+GAP_LOW+(GAP_HIGH-GAP_LOW)*Noise.unit(seed+563);
        // How interior each continental plate is: its distance from its own assembly's core, in that core's own radius.
        var score=new HashMap<Integer,Double>();
        for(var p:continental) {
            double first=Double.POSITIVE_INFINITY;Plate core=cores.getFirst();
            for(var c:cores) {double d=Math.sqrt(distanceSquared(p.center,c.center));if(d<first) {first=d;core=c;}}
            score.put(p.id,first/(spacing*(.84+.27*Noise.unit(core.seed+521)))*(.7+.6*Noise.unit(p.seed+571)));
        }
        continental.sort(Comparator.comparingDouble((Plate p)->score.get(p.id)).thenComparingInt(p->p.id));
        // The planet's own ground, sampled coarsely: where the land is, which plates it blends, and what multiplies the blend.
        boolean cube=config.topology()==PlanetConfig.Topology.CUBE;
        int n=cube?AGE_CUBE_SAMPLES:AGE_SAMPLES,faces=cube?6:1,cells=faces*n*n;
        var traces=new Trace[cells];double[] potential=new double[cells],blend=new double[plateTable.length];
        for(int i=0;i<cells;i++) {
            int face=i/(n*n),x=i/n%n,z=i%n;
            traces[i]=new Trace();
            potential[i]=sample(face,2*(x+.5)/n-1,2*(z+.5)/n-1,blend,traces[i]).potential();
        }
        double[] sorted=potential.clone();Arrays.sort(sorted);
        int q=Math.clamp((int)(cells*config.oceanFraction()),1,cells-1);
        double threshold=(sorted[q-1]+sorted[q])*.5;
        var land=new ArrayList<Trace>();
        double[] area=new double[plateTable.length];
        for(int i=0;i<cells;i++) if(potential[i]>threshold) {
            land.add(traces[i]);
            for(int k=0;k<4;k++) area[traces[i].near[k]]+=traces[i].weight[k];
        }
        if(land.isEmpty()) return;
        double total=0;for(var p:continental) total+=area[p.id];
        if(total<=0) return;
        // Where along the order each plate sits, by the land it holds: 0 at the oldest end of the continental land, 1 at the youngest.
        double[] place=new double[plateTable.length];
        double before=0;
        for(var p:continental) {place[p.id]=(before+area[p.id]/2)/total;before+=area[p.id];}
        // Fit: for a given youngest age, the oldest age that puts `old` of the land past .63; then the youngest that puts `past52` past .52.
        double[] ages=new double[plateTable.length];
        for(var p:plateTable) ages[p.id]=p.age;
        double bottomLow=0,bottomHigh=.6,bottom=0,top=1;
        for(int outer=0;outer<26;outer++) {
            bottom=(bottomLow+bottomHigh)/2;
            double topLow=Math.max(bottom,.5),topHigh=1;
            for(int inner=0;inner<26;inner++) {
                top=(topLow+topHigh)/2;
                if(share(land,continental,place,ages,top,bottom,.63)<old) topLow=top; else topHigh=top;
            }
            top=(topLow+topHigh)/2;
            if(share(land,continental,place,ages,top,bottom,.52)<past52) bottomLow=bottom; else bottomHigh=bottom;
        }
        for(var p:continental) {
            double age=Math.clamp(top-(top-bottom)*place[p.id],0,1);
            plateTable[p.id]=new Plate(p.id,p.seed,p.center,p.motion,true,age,p.thickness);
        }
    }
    /** The share of the sampled land whose age is past {@code bar}, when the continental plates take the ages of a line from {@code top}
     *  (the oldest end of the order) to {@code bottom}. {@code ages} holds every plate's age, and is overwritten for the continental ones. */
    private static double share(List<Trace> land,List<Plate> continental,double[] place,double[] ages,double top,double bottom,double bar) {
        for(var p:continental) ages[p.id]=Math.clamp(top-(top-bottom)*place[p.id],0,1);
        int over=0;
        for(var t:land) {
            double age=0;
            for(int k=0;k<4;k++) age+=t.weight[k]*ages[t.near[k]];
            if(age*t.keep>bar) over++;
        }
        return (double)over/land.size();
    }
    private static Vec3 randomVector(SplittableRandom r) {
        double y=r.nextDouble(-1,1),angle=r.nextDouble(2*Math.PI),radius=Math.sqrt(1-y*y);
        return new Vec3(radius*Math.cos(angle),y,radius*Math.sin(angle));
    }
    public static Boundary classify(double normal,double shear) {
        if(Math.abs(normal)<.08 && shear<.08) return Boundary.PASSIVE;
        if(Math.abs(normal)<Math.max(.12,shear*.45)) return Boundary.TRANSFORM;
        return normal>0 ? Boundary.CONVERGENT : Boundary.DIVERGENT;
    }
    public static double deformation(Boundary kind,boolean continentalA,boolean continentalB,double speed) {
        double activity=Math.min(1.5,Math.abs(speed));
        return switch(kind) {
            case CONVERGENT -> (continentalA&&continentalB ? 155 : continentalA||continentalB ? 55 : 32)*activity;
            case DIVERGENT -> (continentalA&&continentalB ? -65 : 48)*activity;
            case TRANSFORM -> -8*activity;
            case PASSIVE -> 0;
        };
    }
    double delta(double d) { return config.topology()==PlanetConfig.Topology.WRAPPED ? d-2*Math.rint(d/2) : d; }
    double distanceSquared(Vec3 a,Vec3 b) {
        double dx=delta(a.x()-b.x()),dy=a.y()-b.y(),dz=delta(a.z()-b.z());
        return dx*dx+dy*dy+dz*dz;
    }
    /** Summed hotspot swell at a point, in the same units sample() adds to the potential. Island provenance
     *  needs to know which highs a plume raised, and the uplift field cannot say: it also carries arcs,
     *  ridges and margins. Reads the same warped position sample() uses, so the answer is the plume that
     *  actually rendered there rather than one displaced by the plate-boundary warp. */
    public double hotspotRise(int face,double u,double v) {
        Vec3 p=warped(face,u,v);double rise=0;
        for(var hotspot:hotspots) {
            double d=distanceSquared(p,hotspot.centre)/(hotspot.radius*hotspot.radius);
            if(d<12) rise+=hotspot.height*Math.exp(-d);
        }
        return rise;
    }
    /** How close a point lies to the start of a hotspot track, 1 at the oldest volcano and fading over a few
     *  of its radii. A plume arrives as a broad head before it settles into the narrow tail that builds the
     *  chain, and the head's melt is what builds an oceanic plateau, so the plateau belongs at the OLD end of
     *  the track rather than anywhere a noise field happens to peak. Chains are stored youngest first. */
    public double plumeHead(int face,double u,double v) {
        Vec3 p=warped(face,u,v);double head=0;
        for(int i=chainLength-1;i<hotspots.size();i+=chainLength) {
            var oldest=hotspots.get(i);
            head=Math.max(head,Math.exp(-distanceSquared(p,oldest.centre)/(oldest.radius*oldest.radius*PLUME_HEAD_SPREAD)));
        }
        return head;
    }
    /** The point a location is judged from: its direction or grid position displaced by the plate-scale warp that
     *  turns straight bisectors into bays and promontories. Every plate weight and hotspot distance is measured
     *  from here, so anything locating a plate-derived feature on the ground has to go through it too. */
    public Vec3 warped(int face,double u,double v) {
        Vec3 p=config.topology()==PlanetConfig.Topology.CUBE ? CubeProjection.direction(face,u,v) : new Vec3(u,0,v);
        // Deformed plate cells produce bays, promontories and irregular shared margins at two structural scales.
        double f=1.3/spacing;
        double wx=Noise.value(seed+301,p.x()*f,p.y()*f,p.z()*f)*spacing*.38+
                Noise.value(seed+303,p.x()*f*3,p.y()*f*3,p.z()*f*3)*spacing*.12;
        double wz=Noise.value(seed+307,p.x()*f,p.y()*f,p.z()*f)*spacing*.38+
                Noise.value(seed+311,p.x()*f*3,p.y()*f*3,p.z()*f*3)*spacing*.12;
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            wx=RegionalTerrain.field(seed+301,config,face,u,v,config.side()*spacing/2)*spacing*.20;
            wz=RegionalTerrain.field(seed+307,config,face,u,v,config.side()*spacing/2)*spacing*.20;
        }
        p=p.add(new Vec3(wx,config.topology()==PlanetConfig.Topology.CUBE?Noise.value(seed+313,p.x()*f,p.y()*f,p.z()*f)*spacing*.22:0,wz));
        return config.topology()==PlanetConfig.Topology.CUBE?p.normalized():p;
    }
    public Field sample(int face,double u,double v,double[] weights) { return sample(face,u,v,weights,null); }
    /** What {@link #levelAges} needs of one sample: the four plates it blends, their normalised weights, and the factor the age is
     *  multiplied by after the blend (a spreading ridge, a hotspot's plume), which does not depend on any plate's age. The age at the
     *  point is therefore {@code keep * sum(weight[k] * plate[near[k]].age)}, linear in the plates' ages. */
    private static final class Trace { final int[] near=new int[4];final double[] weight=new double[4];double keep=1; }
    private Field sample(int face,double u,double v,double[] weights,Trace trace) {
        Vec3 p=warped(face,u,v);
        Vec3 origin=config.topology()==PlanetConfig.Topology.CUBE ? CubeProjection.direction(face,u,v) : new Vec3(u,0,v);
        double sum=0;int[] nearest={-1,-1,-1,-1};
        for(int i=0;i<plates.size();i++) {
            double w=Math.exp(-distanceSquared(p,plates.get(i).center)/influence);
            weights[i]=w;
            for(int rank=0;rank<4;rank++)if(nearest[rank]<0||w>weights[nearest[rank]]) {
                for(int k=3;k>rank;k--)nearest[k]=nearest[k-1];nearest[rank]=i;break;
            }
        }
        for(int i:nearest)sum+=weights[i];int owner=nearest[0];
        double base=0,age=0,land=0,uplift=0,strongest=0,keep=1;int structuralEdge=0; Boundary boundary=Boundary.PASSIVE;
        for(int i:nearest) {
            double w=weights[i]/sum;weights[i]=w;Plate a=plates.get(i);
            // Cratons do not fill their entire moving plate: stretched continental fragments,
            // submerged margins and intervening young crust can share one plate.
            double crust=30+a.thickness*1.1;
            if(a.continental) {
                Vec3 offset=p.add(a.center.scale(-1));
                double ox=delta(offset.x()),oz=delta(offset.z());
                double angle=Noise.unit(a.seed+37)*Math.PI;
                double along=(ox*Math.cos(angle)+oz*Math.sin(angle))/spacing;
                double across=(-ox*Math.sin(angle)+oz*Math.cos(angle))/spacing;
                double radius=Math.sqrt(along*along*.65+across*across*1.5+offset.y()*offset.y()/(spacing*spacing));
                crust-=95*Noise.smooth(Noise.clamp((radius-.35)/.8,0,1));
            }
            base+=w*(a.continental ? crust : -95-32*Math.sqrt(a.age));
            age+=w*a.age;land+=w*(a.continental ? 1 : 0);
        }
        for(int aRank=0;aRank<4;aRank++)for(int bRank=aRank+1;bRank<4;bRank++) {
            int edgeIndex=pairIndex[nearest[aRank]][nearest[bRank]];
            Edge e=edges.get(edgeIndex);
            double blend=4*weights[e.a]*weights[e.b];
            if(blend<1e-6) continue;
            Plate a=plates.get(e.a),b=plates.get(e.b);
            double activity=Math.min(1.5,Math.abs(e.type==Boundary.TRANSFORM?e.shear:e.convergence));
            double displacement=deformation(e.type,a.continental,b.continental,activity);
            double side=(weights[e.a]-weights[e.b])/(weights[e.a]+weights[e.b]);
            // Ocean-side subduction flexure, inland volcanic arc and ridge crust rejuvenation.
            if(e.type==Boundary.CONVERGENT && !(a.continental&&b.continental)) {
                double arcSide=a.continental?1:b.continental?-1:a.age<b.age?1:-1;
                double signed=side*arcSide;
                Vec3 normal=b.center.add(a.center.scale(-1)).normalized();
                double along=(-p.x()*normal.z()+p.z()*normal.x())/spacing;
                double islands=.55+.45*Math.pow(.5+.5*Math.cos(along*18+Noise.unit(a.seed^b.seed)*9),2);
                displacement+=activity*(-110*Math.exp(-Math.pow(signed/.19,2))+
                        (a.continental||b.continental?165:260)*Math.exp(-Math.pow((signed-.42)/.25,2))*islands);
            }
            if(e.type==Boundary.DIVERGENT) {
                // Only a fast rift opens into a narrow sea. A slow one stays a continental rift valley, which
                // TectonicLandforms cuts in metres of ground; sinking every rift below the waterline had left
                // almost no rift valley on land to cut.
                if(a.continental&&b.continental)displacement-=190*activity*Noise.smooth(Noise.clamp((activity-.45)/.5,0,1))*Math.exp(-Math.pow(side/.4,2));
                else {age*=1-blend*.7;keep*=1-blend*.7;displacement+=activity*(50-35*Math.exp(-Math.pow(side/.18,2)));}
            }
            uplift+=displacement*blend;
            // Only a cell genuinely caught between two plates takes that boundary's class. Interiors and
            // trailing margins stay PASSIVE, which is what distinguishes an inactive margin from an active one.
            if(blend>strongest&&blend>PASSIVE_BLEND) { strongest=blend;boundary=e.type;structuralEdge=edgeIndex; }
        }
        for(var hotspot:hotspots) {
            double d=distanceSquared(p,hotspot.centre)/(hotspot.radius*hotspot.radius);
            // Only the edifice over the plume is freshly volcanic; each one downstream went quiet earlier, so its
            // crust has aged back toward the plate's. Rejuvenating them all equally left the chain's oldest
            // edifice on crust as young as the active one.
            if(d<12) {double rise=hotspot.height*Math.exp(-d);base+=rise;uplift+=rise*.4;double f=1-Math.exp(-d)*.65*(1-.22*hotspot.age);age*=f;keep*=f;}
        }
        // A hierarchy of inherited crustal heterogeneity cuts embayments, peninsulas,
        // continental islands and smaller inlets into the deformed plate-scale outline.
        double wavelength=config.side()*spacing/2;
        double margin=RegionalTerrain.field(seed+331,config,face,u,v,wavelength*.48)*70+
                RegionalTerrain.field(seed+337,config,face,u,v,wavelength*.19)*40+
                RegionalTerrain.field(seed+347,config,face,u,v,wavelength*.075)*18+
                RegionalTerrain.field(seed+349,config,face,u,v,wavelength*.03)*7;
        base+=margin*(.35+.65*land);
        // Ancient breakup corridors retain oceanic crust between continental assemblies.
        // Plate motion may deform these basins, but random neighboring cratons cannot
        // create a land bridge through every intervening ocean basin.
        double first=Double.POSITIVE_INFINITY,second=first;
        for(var core:continentalCores) {
            double distance=Math.sqrt(distanceSquared(p,core.center));
            if(distance<first) {second=first;first=distance;} else second=Math.min(second,distance);
        }
        double separation=1-Noise.smooth(Noise.clamp(((second-first)/spacing-.12)/.46,0,1));
        base-=240*separation;uplift*=1-separation*.8;land*=1-separation;
        if(config.topology()==PlanetConfig.Topology.BOUNDED) {
            double edge=Math.max(Math.abs(u),Math.abs(v));
            // Spread the mandatory ocean buffer over a shelf/slope, not a near-vertical square coastal wall.
            base-=300*Noise.smooth(Noise.clamp((edge-.84)/.16,0,1));
        }
        if(trace!=null) {
            for(int k=0;k<4;k++) {trace.near[k]=nearest[k];trace.weight[k]=weights[nearest[k]];}
            trace.keep=keep;
            return new Field(base+uplift,owner,boundary,age,land,uplift,structuralEdge,null);
        }
        return new Field(base+uplift,owner,boundary,age,land,uplift,structuralEdge,landforms.relief(p,origin,face,u,v,nearest,weights,land,age));
    }
    public List<Plate> plates() { return plates; }
    public List<Hotspot> hotspots() { return hotspots; }
    /** R440. This planet's surface as a share of {@link #HOTSPOT_AREA}, at most 1: what scales how many hotspot chains it
     *  carries and how dense its volcanoes may stand. */
    public static double areaShare(PlanetConfig config) {
        double side=config.side();
        return Math.min(1,side*side*(config.topology()==PlanetConfig.Topology.CUBE?6:1)/HOTSPOT_AREA);
    }
    public List<Edge> edges() { return edges; }
    /** Index into {@link #edges()} of the boundary between two plates. */
    public int edge(int a,int b) { return pairIndex[a][b]; }
    /** Blocks per unit of ln(wa/wb) across a boundary. It changes by 2|ca-cb|/influence per unit of distance
     *  across a bisector, and the typical centre separation is the plate spacing, so one unit is
     *  influence/(2*spacing) in grid units — about 235 m on SMALL, 2.5 km on LARGE and 8.7 km on VERY_LARGE,
     *  which is 3.7 to 8.5 cells: the belt widens in cells as the planet grows, as the fold belts already do. */
    public double seamMetres() { return influence/(2*spacing)*config.side()/2; }
    /** The typical distance between plate centres, in the grid's own units (the whole planet is two across). */
    public double spacing() { return spacing; }
}
