package org.realisticworldgen.planet;

import java.util.*;
import java.util.function.IntToDoubleFunction;

/** R215. Kelp forests: Monterey Bay, the Channel Islands, the Cape of Good Hope, southern Chile, Tasmania. Giant kelp grows
 *  in dense forests on the cold coasts where deep water wells up, because there and nowhere else the three things it needs
 *  come together: water cold enough (it dies back over about 20 C), nitrate brought up from below by upwelling, and rock for
 *  a holdfast within the thirty metres of water that light reaches. It is the cold, fertile counterpart of the coral reef,
 *  which wants the opposite water, and the two never share a coast.
 *
 *  THE CAUSE, every clause read from a field the model already has:
 *  <ul>
 *  <li>COLD water: the column's sea-level temperature, which carries the circulation's warm and cold currents
 *      ({@link OceanCirculation#warmth}), full at or under {@link #COLD_FULL} and gone at {@link #COLD_EDGE}. The edge is
 *      under the .2 at which R042's reef water begins ({@link OceanFloor#reefWater}), so no column a forest holds can be reef
 *      water, whatever its nutrient: the two are disjoint by construction and not by tuning. Water that freezes over
 *      ({@link #ICE_EDGE}) scours its shallows, and holds none.</li>
 *  <li>UPWELLING: {@link OceanCirculation#upwelling}, the divergence of Ekman transport, positive where deep water rises. It
 *      is normalised by the planet's peak, so it is read against its own coasts: {@link #upwellingScale} is the
 *      {@link #UPWELLING_QUANTILE} of the rising water within {@link #COAST_CELLS} cells of land. A downwelling coast grows
 *      no forest, and density climbs with how strongly the water rises.</li>
 *  <li>PRODUCTIVITY: R042's mask, {@link OceanCirculation#productivity}, the nutrient that upwelling and runoff bring onto a
 *      lit shelf. The open gyre, bright and starved, grows none.</li>
 *  <li>ROCK: a holdfast needs rock, and a forest stands on a reef, not on sand or mud ({@link #rockField}): the transport
 *      model's own grade under the water (gravel the waves scoured, the rubble of a volcanic coast), the reach of a rocky or
 *      cliffed shore out across the sea bed, less where sheltered water buries it in silt, and a wave-cut platform.</li>
 *  <li>SHALLOW: the column's own depth, from {@link #SHALLOW_GONE} to {@link #DEEP_GONE} metres, full between: the photic
 *      zone the stipe climbs to the light through, and below the shore's own three metres of surf ({@link Shores#SHALLOW}),
 *      where R255's rock pools belong.</li>
 *  </ul>
 *  The coarse fields are read at a point warped by up to {@link #WARP} blocks, and the product is broken along its edge by
 *  a gentle multiplicative field, so the forest's outline is neither a contour between cell centres nor a line where a
 *  factor reaches zero: a factor that is zero stays zero, and nothing grows where the cause does not hold.
 *
 *  THE REEF the forest stands on is read the same way with its depth and upwelling clauses relaxed (the reach in {@link #column}): rock runs
 *  on past the forest's edge into deeper water and along the coast, thinning into the bed round it, so the edge of a forest
 *  is where the kelp gives out on a reef and not a line where rock stops (R168).
 *
 *  THE FOREST, per column ({@link #column}), each pattern an organic noise field, its octaves turned against each other and
 *  against the block axes, or a per-column draw, and never a lattice (R168):
 *  <ul>
 *  <li>REEF rock and SAND channels between outcrops. Kelp roots on rock only.</li>
 *  <li>URCHIN BARRENS: bare rock where urchins have grazed the kelp away, patches 15 to 50 blocks across, more where the
 *      forest is thin and deep, where drift kelp is scarce and urchins turn to grazing standing plants. Urchins crowd the
 *      barren's edge, where the kelp still stands, and scatter over its middle; nothing grows.</li>
 *  <li>CANOPY stands: giant kelp from its holdfast on the rock to the surface, in stands 4 to 11 blocks across with gaps
 *      between them that let the light down. Denser where the cause is stronger.</li>
 *  <li>UNDERSTORY: short kelp a few blocks tall, and red seaweed in turfs, on the rock between the stands.</li>
 *  </ul>
 *  Pure Java and read at a column, so the census, the renders, the biome source, the surface pass and the decoration all ask
 *  the same question. Built once per planet from the coarse grid: one pass and a relaxed reach, nothing saved. */
public final class KelpForests {
    /** Sea-level temperature (the climate table's scale) at and under which water is cold enough for a full forest, and at
     *  which it holds none. Giant kelp thrives under about 15 C and is gone past about 20. */
    public static final double COLD_FULL=.05,COLD_EDGE=.17;
    /** Water whose surface freezes: ice scours the shallows and shades them all winter. Gone at the edge, full at the other. */
    public static final double ICE_EDGE=-.55,ICE_FULL=-.40;
    /** The temperature at which R042's reef water begins. {@link #COLD_EDGE} must stay under it. */
    public static final double REEF_LINE=.2;
    /** Metres of water: gone at or under {@link #SHALLOW_GONE}, full from {@link #SHALLOW_FULL} to {@link #DEEP_FULL}, gone at
     *  {@link #DEEP_GONE}. */
    public static final double SHALLOW_GONE=3,SHALLOW_FULL=6,DEEP_FULL=22,DEEP_GONE=32;
    /** The reef under and round a forest runs deeper: full to {@link #REEF_DEEP_FULL} metres, gone at {@link #REEF_DEEP_GONE}. */
    public static final double REEF_DEEP_FULL=28,REEF_DEEP_GONE=46;
    /** Rising water, as a share of {@link #upwellingScale}, at which a coast starts to grow kelp and the span to full. */
    public static final double LIFT_LOW=.03,LIFT_SPAN=.4;
    /** Productivity at which the water is fertile enough to start, and the span to full. The mask is .5 on a coast and .2
     *  in a gyre (R042). */
    public static final double FERTILE_LOW=.30,FERTILE_SPAN=.14;
    /** Rock score at which a sea bed starts to hold a forest, and the span to full. */
    public static final double ROCK_LOW=.22,ROCK_SPAN=.38;
    /** Habitat over which a column is in a forest, and at which the forest is at its densest. */
    public static final double FOREST=.16,DENSE=.55;
    /** Habitat from which the kelp starts to thin in toward the forest's line: plants grow a little way outside the line the
     *  biome is claimed to, as a forest's edge is ragged. */
    public static final double FRINGE=.08;
    /** Reach at which the reef starts to show through the bed, and the span to where it is laid wherever its outcrops are. */
    public static final double REEF_LOW=.03,REEF_SPAN=.12;
    /** Barren field over which grazed rock is bare. */
    static final double BARREN=.32;
    /** How far out across the sea bed a rocky or cliffed shore's reef runs, in metres: full to {@link #REEF_NEAR}. */
    public static final double REEF_NEAR=250,REEF_REACH=1600;
    /** Cells from land within which the upwelling is counted for its scale, and the quantile taken. */
    public static final int COAST_CELLS=3;
    public static final double UPWELLING_QUANTILE=.9;
    /** Blocks the coarse fields are read off a column, at most. */
    public static final double WARP=28;

    /** What the sea bed of a column is: NONE is the bed the surface pass would lay anyway. */
    public enum Floor {NONE,SAND,ROCK,BARREN}
    /** What stands on it. */
    public enum Growth {NONE,CANOPY,SHORT_KELP,RED_SEAWEED,URCHIN}
    /** A column. {@code kelp} is the short kelp's height in blocks (the canopy reaches the surface, whatever it is). */
    public record Column(double habitat,double density,Floor floor,Growth growth,int kelp) {}
    public static final Column OUTSIDE=new Column(0,0,Floor.NONE,Growth.NONE,0);

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final long seed;
    private final int sea;
    private final float[] rock;
    private final double upwellingScale;

    /** The kelp forests of a planet, built once on first use and held on the planet itself, so it is collected with it. */
    public static KelpForests of(PlanetModel planet) {
        var built=planet.derived(KelpForests.class);
        if(built!=null) return built;
        return planet.deriveOnce(KelpForests.class,()->new KelpForests(planet));
    }

    KelpForests(PlanetModel model) {
        this.model=model;grid=model.grid;seed=model.seed;sea=model.config.seaLevel();
        rock=rockField(model);
        upwellingScale=upwellingScale(model);
    }

    // The scale depends on the grid and the ocean alone. Asking for it from the desert must
    // neither build kelp's rock field nor wait for any other biome to finish.
    private record CoastalScale(double value) {}

    /** The {@link #UPWELLING_QUANTILE} of rising water over the sea within {@link #COAST_CELLS} of land: what strong coastal
     *  upwelling measures on this planet. The field is normalised by its single strongest cell anywhere, which is not a coast's
     *  measure. */
    static double upwellingScale(PlanetModel model) {
        return model.deriveOnce(CoastalScale.class,()->new CoastalScale(measureScale(model.grid,
                model.config.seaLevel(),model::height,model.circulation::upwelling))).value();
    }

    static double measureScale(PlanetGrid grid,int sea,IntToDoubleFunction height,IntToDoubleFunction upwelling) {
        float[] values=new float[grid.count];
        for(int i=0;i<grid.count;i++) values[i]=(float)height.applyAsDouble(i);
        int[] near=OceanFloor.shoreDistance(grid,values,sea,COAST_CELLS+1);
        // Reuse the height scratch for the positive coastal samples. The write index never
        // passes the cell just read, and sorting floats preserves the original rounded quantile.
        int count=0;
        for(int i=0;i<grid.count;i++) {
            if(values[i]>sea||near[i]>COAST_CELLS) continue;
            double up=upwelling.applyAsDouble(i);
            if(up>0) values[count++]=(float)up;
        }
        if(count==0) return 1;
        Arrays.sort(values,0,count);
        return Math.max(1e-4,values[Math.min(count-1,(int)Math.floor(count*UPWELLING_QUANTILE))]);
    }

    /** How much of a coarse sea cell's bed is rock a holdfast can take, 0..1.
     *
     *  Three sources, the most of them: the transport model's own grade under the water, where gravel is the bed the waves
     *  scoured bare and volcanic rubble a young coast's broken lava, sand a bed with reef outcrops in it, and silt, clay,
     *  peat and ooze a bed with none; the reach of a rocky or cliffed shore ({@link Coasts.Kind}) out across the sea bed,
     *  full for {@link #REEF_NEAR} metres and gone by {@link #REEF_REACH}, which fine sediment under sheltered water buries;
     *  and a wave-cut platform planed at a cliff's foot. Softened over the neighbouring sea cells, so the field the columns
     *  interpolate has no single-cell spikes. */
    static float[] rockField(PlanetModel model) {
        var grid=model.grid;int count=grid.count,sea=model.config.seaLevel();double cellWidth=model.config.cellWidth();
        var transport=model.transport;var coasts=model.coasts;
        // Metres from the nearest rocky shore over sea cells, relaxed with straight and diagonal steps (an octagon, not the
        // square a count of cells draws), and only as far as the reef reaches.
        float[] distance=new float[count];Arrays.fill(distance,Float.MAX_VALUE);
        int[] queue=new int[1024];int head=0,tail=0;
        for(int i=0;i<count;i++) {
            if(model.height(i)<=sea) continue;
            var kind=coasts.kind(i);
            if(kind!=Coasts.Kind.ROCKY&&kind!=Coasts.Kind.CLIFF) continue;
            distance[i]=0;
            if(tail==queue.length) queue=Arrays.copyOf(queue,queue.length*2);
            queue[tail++]=i;
        }
        while(head<tail) {
            int cell=queue[head++];
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;
                int to=grid.neighbor(cell,dx,dz);
                if(to==cell||model.height(to)>sea) continue;
                float d=(float)(distance[cell]+(dx!=0&&dz!=0?Math.sqrt(2):1)*cellWidth);
                if(d>=distance[to]||d>REEF_REACH+cellWidth) continue;
                distance[to]=d;
                if(tail==queue.length) {
                    if(head>queue.length/2) {System.arraycopy(queue,head,queue,0,tail-head);tail-=head;head=0;}
                    else queue=Arrays.copyOf(queue,queue.length*2);
                }
                queue[tail++]=to;
            }
        }
        float[] raw=new float[count];
        for(int i=0;i<count;i++) {
            if(model.height(i)>sea) continue;
            var grade=transport.sediment(i);
            double bed=switch(grade) {
                case GRAVEL -> 1;
                case VOLCANIC -> .7;
                case SAND -> .3;
                case CARBONATE -> .2;
                default -> 0;
            };
            double shore=0;
            if(distance[i]<Float.MAX_VALUE) {
                shore=1-Noise.smooth(Noise.clamp((distance[i]-REEF_NEAR)/(REEF_REACH-REEF_NEAR),0,1));
                boolean fine=grade==Sediment.SILT||grade==Sediment.CLAY||grade==Sediment.ORGANIC;
                // Sheltered water settles its silt over the rock; an exposed coast keeps its reef clean.
                if(fine) shore*=Noise.smooth(Noise.clamp((coasts.exposure(i)-.15)/.35,0,1));
            }
            double platform=coasts.has(i,Coasts.Form.WAVE_CUT_PLATFORM)?.9:0;
            raw[i]=(float)Math.max(bed,Math.max(shore,platform));
        }
        float[] soft=raw.clone();
        for(int i=0;i<count;i++) {
            if(model.height(i)>sea) continue;
            double sum=2*raw[i];int n=2;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                if(dx==0&&dz==0) continue;
                int to=grid.neighbor(i,dx,dz);
                if(to==i||model.height(to)>sea) continue;
                sum+=raw[to];n++;
            }
            soft[i]=(float)(sum/n);
        }
        return soft;
    }

    /** The planet's coastal upwelling scale ({@link #upwellingScale}). */
    public double upwellingScale() {return upwellingScale;}
    /** The softened rock field over the coarse grid. */
    public float[] rockField() {return rock;}

    /** Whether a column is open sea a reef or a forest could lie in at all: the cheap gates, before any field is read. The
     *  surface pass and the decoration ask this of every sea column first. */
    public boolean candidate(PlanetModel.Sample s) {
        if(!Shores.sea(s,sea)) return false;
        double depth=sea-s.height(),t=s.temperature();
        return depth>SHALLOW_GONE&&depth<REEF_DEEP_GONE&&t<COLD_EDGE&&t>ICE_EDGE;
    }
    /** The factors at a column: the cause's clauses, read once. {@code rising} and {@code shallow} are the forest's;
     *  {@code risingReef} and {@code shallowReef} the reef's, relaxed. */
    private record Factors(double cold,double shallow,double shallowReef,double rising,double risingReef,double fertile,double rocky,double lift) {
        static final Factors NONE=new Factors(0,0,0,0,0,0,0,0);
    }
    private Factors factors(PlanetModel.Sample s,int blockX,int blockZ) {
        if(!candidate(s)) return Factors.NONE;
        double t=s.temperature(),depth=sea-s.height();
        double cold=Noise.smooth(Noise.clamp((COLD_EDGE-t)/(COLD_EDGE-COLD_FULL),0,1))*Noise.smooth(Noise.clamp((t-ICE_EDGE)/(ICE_FULL-ICE_EDGE),0,1));
        // The inshore edge wanders up to four metres deeper, in lobes and at block scale, so the reef and the kelp do not end on
        // one depth contour where a steep shore puts that contour a few blocks from the beach along its whole length.
        double wander=2.6*(.5+.5*field(0x6E1F0A61L,blockX,blockZ,13,.53))+1.2*(.5+.5*field(0x6E1F0A62L,blockX,blockZ,4.7,1.91));
        double inshore=Noise.smooth(Noise.clamp((depth-SHALLOW_GONE-wander)/(SHALLOW_FULL-SHALLOW_GONE),0,1));
        double shallow=inshore*(1-Noise.smooth(Noise.clamp((depth-DEEP_FULL)/(DEEP_GONE-DEEP_FULL),0,1)));
        double shallowReef=inshore*(1-Noise.smooth(Noise.clamp((depth-REEF_DEEP_FULL)/(REEF_DEEP_GONE-REEF_DEEP_FULL),0,1)));
        if(cold<=0||shallowReef<=0) return Factors.NONE;
        var p=warped(blockX,blockZ);
        double lift=grid.interpolateCubic(model.circulation.upwellingField(),p.face(),p.u(),p.v())/upwellingScale;
        double rising=Noise.smooth(Noise.clamp((lift-LIFT_LOW)/LIFT_SPAN,0,1));
        // The reef does not need the water to rise: it fades out across the line where it starts to, so a forest's ends along
        // a coast are kelp giving out on rock.
        double risingReef=Noise.smooth(Noise.clamp((lift+.04)/(LIFT_LOW+.24),0,1));
        if(risingReef<=0) return Factors.NONE;
        double fertile=Noise.smooth(Noise.clamp((grid.interpolateCubic(model.circulation.productivityField(),p.face(),p.u(),p.v())-FERTILE_LOW)/FERTILE_SPAN,0,1));
        double rocky=Noise.smooth(Noise.clamp((grid.interpolateCubic(rock,p.face(),p.u(),p.v())-ROCK_LOW)/ROCK_SPAN,0,1));
        return new Factors(cold,shallow,shallowReef,rising,risingReef,fertile,rocky,lift);
    }
    /** The rising water at a column as the rule reads it (warped), as a share of {@link #upwellingScale}. */
    public double lift(int blockX,int blockZ) {
        var p=warped(blockX,blockZ);
        return grid.interpolateCubic(model.circulation.upwellingField(),p.face(),p.u(),p.v())/upwellingScale;
    }

    /** The cause at a column, 0..1, before the edge is broken: cold, rising, fertile, rocky, shallow. */
    public double cause(PlanetModel.Sample s,int blockX,int blockZ) {
        var f=factors(s,blockX,blockZ);
        return f.cold*f.shallow*f.rising*f.fertile*f.rocky;
    }
    /** The habitat at a column: the cause, its edge broken by a field that multiplies it, so no column the cause gives
     *  nothing can hold a forest. */
    public double habitat(PlanetModel.Sample s,int blockX,int blockZ) {
        double cause=cause(s,blockX,blockZ);
        return cause<=0?0:Math.min(1,cause*edge(blockX,blockZ));
    }
    private double edge(int blockX,int blockZ) {
        return 1+.38*field(0x6E1F0A11L,blockX,blockZ,61,.61)+.16*field(0x6E1F0A12L,blockX,blockZ,17,2.3);
    }
    /** Whether a column's water is a kelp forest's: the biome source's claim and the census's forest. */
    public boolean forest(PlanetModel.Sample s,int blockX,int blockZ) {return habitat(s,blockX,blockZ)>=FOREST;}
    public boolean forest(int blockX,int blockZ) {return forest(model.column(blockX,blockZ),blockX,blockZ);}

    private CubeProjection.FacePoint warped(int blockX,int blockZ) {
        double wx=WARP*field(0x6E1F0A01L,blockX,blockZ,83,.37),wz=WARP*field(0x6E1F0A02L,blockX,blockZ,83,1.19);
        return grid.facePoint(blockX+wx,blockZ+wz);
    }
    private double rockAt(int blockX,int blockZ) {
        var p=warped(blockX,blockZ);
        return grid.interpolateCubic(rock,p.face(),p.u(),p.v());
    }
    /** Value noise read in coordinates turned by {@code angle} radians and scaled by {@code scale} blocks: each octave on its
     *  own turn, so no two share the lattice's axes and none shares the blocks' (value noise left on the block axes drew a
     *  barren with straight top and bottom edges). */
    private double field(long salt,int blockX,int blockZ,double scale,double angle) {
        double c=Math.cos(angle),s=Math.sin(angle);
        return Noise.value(seed^salt,(blockX*c-blockZ*s)/scale,0,(blockX*s+blockZ*c)/scale);
    }

    /** A column: its bed and what grows on it, or {@link #OUTSIDE}. */
    public Column column(int blockX,int blockZ) {return column(model.column(blockX,blockZ),blockX,blockZ);}
    public Column column(PlanetModel.Sample s,int blockX,int blockZ) {
        var f=factors(s,blockX,blockZ);
        if(f.cold<=0) return OUTSIDE;
        double edge=edge(blockX,blockZ);
        double habitat=Math.min(1,f.cold*f.shallow*f.rising*f.fertile*f.rocky*edge);
        double reach=Math.min(1,f.cold*f.shallowReef*f.risingReef*f.fertile*f.rocky*edge);
        if(reach<REEF_LOW&&habitat<FRINGE) return OUTSIDE;
        double density=Noise.clamp((habitat-FOREST)/(DENSE-FOREST),0,1),depth=sea-s.height();
        // Reef and sand: rock outcrops with sand in the channels between, more rock where the bed is rockier; the outcrops
        // thin into the bed round them as the reef's reach fades.
        double shows=Noise.smooth(Noise.clamp((reach-REEF_LOW)/REEF_SPAN,0,1));
        double reef=.75*rockAt(blockX,blockZ)+.22*density+.30*field(0x6E1F0A21L,blockX,blockZ,21,.83)+.14*field(0x6E1F0A22L,blockX,blockZ,6.5,2.71);
        boolean forest=habitat>=FOREST;
        if(reef<.5+.7*(1-shows)) return new Column(habitat,density,forest?Floor.SAND:Floor.NONE,Growth.NONE,0);
        // The kelp thins toward the forest's line from a little outside it.
        double grows=Noise.smooth(Noise.clamp((habitat-FRINGE)/(FOREST-FRINGE),0,1));
        // Urchin barrens: grazed rock, in patches, more in thin and deep reaches.
        double barren=.50*field(0x6E1F0A31L,blockX,blockZ,47,1.07)+.30*field(0x6E1F0A32L,blockX,blockZ,15,2.02)
                +.08*Noise.smooth(Noise.clamp((depth-10)/14,0,1))-.22*density;
        double draw=unit(blockX,blockZ,1);
        if(barren>BARREN&&grows>0) {
            // Urchins crowd the barren's edge, where the kelp still stands, and scatter over its middle.
            double front=Noise.clamp(1-(barren-BARREN)/.12,0,1);
            return new Column(habitat,density,Floor.BARREN,draw<(.06+.16*front)*grows?Growth.URCHIN:Growth.NONE,0);
        }
        if(grows<=0) return new Column(habitat,density,Floor.ROCK,Growth.NONE,0);
        // Canopy stands and the gaps between them that let the light down.
        double stand=.60*field(0x6E1F0A41L,blockX,blockZ,11,.29)+.28*field(0x6E1F0A42L,blockX,blockZ,4.3,1.43)
                +.6*(density-.5)-.25*Noise.smooth(Noise.clamp((SHALLOW_FULL+1-depth)/3,0,1));
        if(stand>0&&draw<(.12+.24*Noise.smooth(Noise.clamp(stand/.35,0,1)))*grows) return new Column(habitat,density,Floor.ROCK,Growth.CANOPY,0);
        double under=unit(blockX,blockZ,2);
        if(under<(.08+.10*density)*grows) {
            int room=(int)Math.floor(depth)-2;
            int height=Math.max(1,Math.min(room,2+(int)(unit(blockX,blockZ,3)*6)));
            return new Column(habitat,density,Floor.ROCK,Growth.SHORT_KELP,height);
        }
        // Red seaweed in turfs a few blocks across rather than a sprinkle.
        double turf=Noise.smooth(Noise.clamp(.5+.9*field(0x6E1F0A51L,blockX,blockZ,7.5,.97),0,1));
        if(under<(.08+.42*turf)*grows) return new Column(habitat,density,Floor.ROCK,Growth.RED_SEAWEED,0);
        return new Column(habitat,density,Floor.ROCK,Growth.NONE,0);
    }
    /** Whether the bed at a column is laid bare rock rather than sediment: the reef and the barrens. */
    public boolean rockFloor(PlanetModel.Sample s,int blockX,int blockZ) {
        var floor=column(s,blockX,blockZ).floor();
        return floor==Floor.ROCK||floor==Floor.BARREN;
    }
    private double unit(int blockX,int blockZ,int salt) {
        return Noise.unit(seed^0x6E1F0B00L^salt*0x9E3779B97F4A7C15L^(long)blockX*0xC2B2AE3D27D4EB4FL^(long)blockZ*0x165667B19E3779F9L);
    }
}
