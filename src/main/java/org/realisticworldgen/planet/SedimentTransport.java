package org.realisticworldgen.planet;

import java.util.*;

/** Four grain fractions move over an acyclic land-to-abyssal graph and settle at different energies. */
public final class SedimentTransport {
    private static final double[] SETTLING={6,1.7,.34,.065};
    /** Wave energy at a fully exposed shore and the depth over which it decays. Breaking and shoaling waves
     *  stir the bed down to about wave base and no further, so the inner shelf keeps its sand and the fines
     *  it winnows settle on the outer shelf: a depth gradient the current term alone never produced, because
     *  it had no depth in it. */
    private static final double WAVE=1.4,WAVE_BASE=7;
    private static final double[] MARINE_RAIN={0,.1,.35,.55};
    /** The bed energy at which half of a marine cell's own supply is worked off the bed rather than rained out
     *  of the water column. Anchored on wave base, which is the depth where waves stop stirring the bed: the
     *  wave term there is WAVE/e=.51, so the blend is half and half at exactly the depth the rest of the model
     *  already calls the limit of wave work. On a still abyssal floor the bed energy is .0088 and only 1.7% of
     *  the supply comes off the bed, which is what keeps the deep mud. */
    private static final double BED_WORK=.5;
    private final int[] receiver;
    private final float[][] deposit,carried;
    private final byte[] classification;
    /** log1p of the total deposit per cell, kept so the surface builder can INTERPOLATE the thickness of the
     *  sediment cover instead of reading it at the rounded cell. Read per cell, the integer block thickness
     *  stepped on every cell wall and drew the grid into the sea bed. Stored as the log because the deposit
     *  spans orders of magnitude between a starved slope and a delta front, and interpolating the raw value
     *  lets one river mouth dominate every cell it is bilinearly mixed into. */
    private final float[] cover;
    public final double production,totalDeposition;
    private static final Sediment[] CLASSES=Sediment.values();
    public SedimentTransport(PlanetGrid grid,Drainage drainage,Geology geology,float[] height,float[] moisture,float[] temperature,
                             OceanCirculation circulation,OceanFloor floor,float[] exposure,ShoreForms shoreForms,Deltas deltas) {
        float[] currentX=circulation.currentXField(),currentZ=circulation.currentZField();
        int count=grid.count,sea=grid.config.seaLevel();receiver=new int[count];Arrays.fill(receiver,-1);
        deposit=new float[4][count];carried=new float[4][count];classification=new byte[count];
        double[][] incoming=new double[7][count];Integer[] order=new Integer[count];
        for(int i=0;i<count;i++) {
            order[i]=i;
            if(height[i]>sea) receiver[i]=drainage.downstream(i);
            else {
                // Marine transport can move with currents, but must descend the shelf/slope to stay acyclic.
                double best=-1e9;
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
                    int to=grid.neighbor(i,dx,dz);if(to==i||height[to]>=height[i]-.0001)continue;
                    double length=Math.hypot(dx,dz),slope=(height[i]-height[to])/length;
                    double score=slope+.7*(currentX[i]*dx+currentZ[i]*dz)/length;
                    if(score>best) {best=score;receiver[i]=to;}
                }
            }
        }
        Arrays.sort(order,Comparator.<Integer>comparingDouble(i->height[i]>sea?drainage.spill(i):height[i]).reversed().thenComparingInt(i->i));
        double produced=0,deposited=0;
        for(int i:order) {
            int to=receiver[i];boolean land=height[i]>sea;var rock=geology.province(i);
            double slope=to<0?0:Math.max(0,height[i]-height[to])/grid.config.cellWidth();
            double source=land?geology.weathering(i)*(.1+moisture[i])*(1+Math.min(4,slope*12)):.001;
            double coarse=.08+.42*rock.hardness,sand=.26+.18*(1-rock.hardness),silt=.22,clay=1-coarse-sand-silt;
            double depth=sea-height[i];
            // The continental slope is cut by distance offshore. A shallow input plane can still
            // read as surf there after the bed has dropped tens of metres below the waves.
            // Keep routing on the acyclic coarse graph, but sort that load at the actual depth.
            var zone=floor.zone(i);
            if(zone==OceanFloor.Province.SLOPE)
                depth=Math.max(0,sea-floor.bed(grid.face(i),grid.u(i),grid.v(i)));
            // A lake is still water on land: the routed surface stands above the ground, so the flow that
            // arrives spreads out and loses its energy. Without this the lake floor took the energy of a river
            // on the same gradient and kept the coarse load a lake actually drops at its inflow.
            double ponded=land?Noise.clamp((drainage.spill(i)-height[i])/2,0,1):0;
            double energy=land?Math.log1p(drainage.accumulation(i))*(.015+slope*3)*(1-.85*ponded):
                    (.035+slope*2)*(.25+Math.hypot(currentX[i],currentZ[i]))+WAVE*exposure[i]*Math.exp(-depth/WAVE_BASE);
            // What settles out of the water column onto a starved sea floor is pelagic rain — clay and silt, a
            // little sand — not weathered bedrock. Giving marine cells the rock fractions of the crust under
            // them made the whole shelf and slope "volcanic gravel" wherever no river reached: 91% of the LARGE
            // slope measured VOLCANIC before this, and the inner-sand to outer-mud gradation was hidden under it.
            //
            // But a sea bed is only starved where nothing reaches it. Where waves and currents DO reach it the
            // bed is worked — cut, winnowed, abraded — and what that releases is the grain of the rock under
            // it, so a marine cell's own supply is a blend and the weight is the energy doing the working.
            // Pure rain was wrong in both directions: it left the surf zone, which is the most energetic bed
            // on the planet, with no source for the sand a beach is made of, and it gave 58% of all cells
            // (112,322 of 192,367 over three SMALL seeds) literally zero coarse grain, so their grain-size
            // sorting was undefined rather than merely fine. The deep is unmoved — 1.7% worked at .0088 of
            // bed energy — and the inner shelf inside wave base now grades to sand, which is the gradient the
            // WAVE term above was added to produce.
            double worked=land?1:energy/(energy+BED_WORK);
            double[] fractions={coarse,sand,silt,clay};produced+=source;
            if(!land) for(int grain=0;grain<4;grain++) fractions[grain]=worked*fractions[grain]+(1-worked)*MARINE_RAIN[grain];
            for(int grain=0;grain<4;grain++) incoming[grain][i]+=source*fractions[grain];
            // Provenance is carried by the same share: grain worked off a basalt bed is volcanic, grain that
            // rained out of the water column above it is not, and on land worked is 1 so this is unchanged.
            incoming[4][i]+=rock==Geology.Province.VOLCANIC?source*worked:0;
            incoming[5][i]+=rock==Geology.Province.CARBONATE?source*worked:0;
            incoming[6][i]+=land&&moisture[i]>.7?source*.45:0;
            double available=0,outgoing=0;
            for(int grain=0;grain<4;grain++) {
                double amount=incoming[grain][i],fraction=to<0?0:energy/(energy+SETTLING[grain]);
                double retained=amount*(1-fraction);deposit[grain][i]=(float)retained;carried[grain][i]=(float)(amount*fraction);
                available+=amount;outgoing+=amount*fraction;deposited+=retained;
                if(to>=0)incoming[grain][to]+=amount*fraction;
            }
            double carriedFraction=available>0?outgoing/available:0;
            if(to>=0)for(int provenance=4;provenance<7;provenance++)incoming[provenance][to]+=incoming[provenance][i]*carriedFraction;
            int dominant=0;for(int g=1;g<4;g++)if(deposit[g][i]>deposit[dominant][i])dominant=g;
            Sediment kind=switch(dominant) {case 0->Sediment.GRAVEL;case 1->Sediment.SAND;case 2->Sediment.SILT;default->Sediment.CLAY;};
            // The surf zone is a sorting machine the fluvial model does not contain: breaking waves abrade
            // clasts into sand and winnow silt and clay seaward, so a wave-washed shore is sand almost
            // everywhere — including on a basalt coast, where the product is dark sand rather than the parent
            // rock. Only a steep coast cut into hard rock keeps a bare rock or cobble shore, which is what a
            // stony shore actually is. Without this, provenance alone decided a beach: oceanic crust is
            // volcanic province, so every coastal cell whose own production outweighed its river supply
            // surfaced in basalt and tuff, which is most of them on a small planet.
            boolean surf=depth>-5&&depth<6&&!(slope>.15&&rock.hardness>.62&&steepBank(grid,height,i,to));
            // The complement of that inside the same band, named because it needs its own answer: a shore the
            // surf could NOT sort is steep ground cut into hard rock with the waves breaking on it, and what
            // such a shore shows is the parent rock, not whatever grade happened to settle. Provenance used to
            // say this — a marine cell counted the crust under it as its own supply, so a basalt headland came
            // out VOLCANIC — and when marine supply became pelagic rain the statement was lost with it: at
            // seed 847 SMALL, 19.6% of the shore band read as rock before and 13.0% after, with 227 of its
            // 3249 cells falling through the whole chain to the dominant pelagic grain and surfacing as SILT,
            // which places mud blocks at the foot of a wave-cut cliff.
            boolean scoured=depth>-5&&depth<6&&!surf;
            // How much life the water overhead supports, which decides what rains down onto the floor.
            double fertility=land?0:circulation.productivity(i);
            var province=floor.province(i);
            // Past the foot of the slope the floor is starved of land-derived grain: the abyssal class keys on the
            // bathymetric zone the sea floor model built, so sediment and bathymetry agree about where it is.
            boolean pastSlope=zone==OceanFloor.Province.RISE||zone==OceanFloor.Province.ABYSSAL_PLAIN;
            if(pastSlope&&available<.08&&province!=OceanFloor.Province.FAN&&province!=OceanFloor.Province.CANYON)kind=Sediment.ABYSSAL;
            // A barrier island or spit is a wave-built sand body wherever it stands.
            else if(shoreForms.cover(i)==ShoreForms.Cover.BAR)kind=Sediment.SAND;
            // A bank or an atoll is a carbonate factory whatever the rivers bring: the platform is built by what
            // grows on it, not by what is delivered to it.
            else if(!land&&(province==OceanFloor.Province.BANK||shoreForms.cover(i)==ShoreForms.Cover.REEF)
                    &&OceanFloor.reefWater(temperature[i],fertility)>.3)kind=Sediment.CARBONATE;
            else if(!surf&&incoming[4][i]>available*.65)kind=Sediment.VOLCANIC;
            // A reef needs warm, clear, NUTRIENT-POOR water. Fertility is a disqualifier here rather than a
            // help: carbonate platforms do not grow in an upwelling zone, which is why the productive coasts
            // of a real ocean are fisheries and the barren ones are reefs.
            else if(depth>0&&depth<18&&OceanFloor.reefWater(temperature[i],fertility)>0&&incoming[5][i]>available*.4)kind=Sediment.CARBONATE;
            // Turbidity currents run down a canyon and drop sand where they spread at the foot of the slope: a
            // fan is a sand body in the middle of the mud, which is how one is recognised in a core.
            else if(province==OceanFloor.Province.FAN||province==OceanFloor.Province.CANYON)kind=Sediment.SAND;
            // Below a productive surface the floor collects the remains of what lived in it. Bounded in
            // depth so it cannot reach the starved deep, which is what makes the abyssal plain abyssal.
            else if(depth>18&&depth<120&&fertility>.55)kind=Sediment.ORGANIC;
            else if(depth>-4&&depth<3&&slope<.015&&incoming[6][i]>available*.18)kind=Sediment.ORGANIC;
            // A delta plain in hot, wet air is a mangrove swamp: the lobes are trapped mud held in roots rather
            // than wave-sorted sand, so the ground takes the organic class and its mud and mangrove-root blocks.
            else if(depth>-4&&depth<4&&mangroveDelta(i,grid,deltas,temperature,moisture))kind=Sediment.ORGANIC;
            // Last before the surf rule, so every other shore form keeps its claim and only the fallthrough is
            // caught: basalt where the rock is volcanic, a cobble shore otherwise, both of which read as the
            // stony coast they are instead of as mud.
            else if(scoured)kind=rock==Geology.Province.VOLCANIC?Sediment.VOLCANIC:Sediment.GRAVEL;
            else if(surf)kind=Sediment.SAND;
            // A basin whose water evaporates faster than it drains leaves its dissolved load behind as a
            // crust. The condition is the definition: ground that PONDS — the routed surface stands above it,
            // so water collects here rather than running through — in air dry and warm enough to take that
            // water back. Whatever grain the transport model delivered is buried under the evaporite, which
            // is why this is tested last and overrides the fluvial answer.
            //
            // ARIDITY is the condition, not warmth. The floor here was temperature > .15, and it emptied the class:
            // closed basins cover 2.4% of LARGE's land and hot dry air 3.4%, but a basin is usually a mountain
            // basin and the lapse rate makes it cold, so of 4,179 ponding cells only 238 were warm enough and 59
            // were warm AND dry -- which, after the biome rule's own clauses, left two salt flats on a LARGE planet.
            // The largest salt flat on Earth, the Salar de Uyuni, sits at 3,650 m in cold air; what makes one is
            // evaporation outrunning inflow. So only frozen ground is excluded, at the same -.45 line the model
            // uses for a frozen spray band, because a basin that cold holds ice and snow rather than a salt pan.
            if(kind!=Sediment.VOLCANIC&&height[i]>sea&&drainage.spill(i)-height[i]>.1
                    &&moisture[i]<.3&&temperature[i]>SubBiomes.SALT_FROST) kind=Sediment.EVAPORITE;
            classification[i]=(byte)kind.ordinal();
        }
        cover=new float[count];
        for(int i=0;i<count;i++) cover[i]=(float)Math.log1p(deposition(i));
        production=produced;totalDeposition=deposited;
        if(Math.abs(production-totalDeposition)>Math.max(1e-7,production*1e-8))throw new IllegalStateException("Sediment transport failed mass conservation");
    }
    /** A steep receiver alone can be a shelf break below a flat beach.
     *  Require steep hard ground rising behind the waterline too. Both
     *  slopes use actual neighbour distances, including diagonal links. */
    static boolean steepBank(PlanetGrid grid,float[] heights,int i,int to) {
        if(to<0) return false;
        double rise=.15*grid.config.cellWidth();
        int sea=grid.config.seaLevel();
        boolean downhill=false,inland=false;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0) continue;
            int j=grid.neighbor(i,dx,dz);
            double required=dx==0||dz==0?rise:rise*Math.sqrt(2);
            if(j==to&&heights[i]-heights[j]>required) downhill=true;
            if(heights[j]-Math.max(sea,heights[i])>required) inland=true;
        }
        return downhill&&inland;
    }
    /** Whether a cell lies on a delta lobe in air hot and wet enough for mangroves: the one test the sediment
     *  classes and the coast classes both read. */
    static boolean mangroveDelta(int cell,PlanetGrid grid,Deltas deltas,float[] temperature,float[] moisture) {
        if(temperature[cell]<.45||moisture[cell]<.45) return false;
        int sea=grid.config.seaLevel();
        return deltas.surface(grid.face(cell),grid.x(cell),grid.z(cell),sea-8,sea)>sea-6;
    }
    public int receiver(int cell) {return receiver[cell];}
    public float deposited(int grain,int cell) {return deposit[grain][cell];}
    public float carried(int grain,int cell) {return carried[grain][cell];}
    public double deposition(int cell) {return deposit[0][cell]+deposit[1][cell]+deposit[2][cell]+deposit[3][cell];}
    /** log1p of {@link #deposition}, as a field the grid can interpolate. See the field comment. */
    public float[] coverField() {return cover;}
    public Sediment sediment(int cell) {return CLASSES[classification[cell]];}
}
