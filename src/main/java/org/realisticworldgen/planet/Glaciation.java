package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.Comparator;

/** Glacial erosion and deposition, cut into the COARSE height field before drainage is routed.
 *
 *  Ice is routed the way water is and then allowed to do what water cannot. A river cuts a V, because it
 *  erodes at a point on its bed; a glacier fills its valley and scours the walls as well as the floor, so
 *  it leaves a U, and it keeps cutting below the level its outlet could drain to â€” which is why a glacial
 *  trough over-deepens into a rock basin and, where it reaches the sea, into a fjord. Both follow from
 *  eroding in proportion to ICE FLUX rather than to water discharge, and from spreading that erosion across
 *  the valley instead of concentrating it on a line.
 *
 *  Placed before drainage so the rest of the model inherits the result: rivers run down the troughs, lakes
 *  fill the rock basins and the kettle hollows behind moraines, and none of it needs glacier-specific code.
 *  Lowering is safe here for the same reason it is safe for craters â€” a coarse-field edit is written once
 *  and interpolated smoothly afterwards, so there is no nearest-feature choice to flip into a cliff. */
public final class Glaciation {
    private Glaciation() {}
    /** Temperature at which ice begins to persist year round, in the model's [-1,1] climate scale. */
    public static final double FREEZING=-.28;
    /** How much colder a glacial maximum is than the climate the model carries, on that same scale.
     *
     *  The model holds ONE climate, which is the climate a player lands in. But an ice sheet is the one landform
     *  whose ground outlives it by ten thousand years: the drift, the kettles and the deranged drainage of the
     *  northern plains are all ice that is no longer there. R391 is about exactly that ground, so it needs to be able
     *  to ask where the ice REACHED and not only where it still stands, and the honest way to ask is to run this
     *  class's own accumulation recipe at a colder climate rather than to invent a second field.
     *
     *  The number is a quaternary maximum: about five degrees of global cooling, which on a scale whose five thermal
     *  bands span two units is a third of a band and a bit. It is deliberately not larger -- at half a unit the ice
     *  reached into the temperate band and the "formerly glaciated" belt became most of a hemisphere. */
    public static final double MAXIMUM_COOLING=.36;
    /** Where snow accumulates faster than it melts, 0 to 1, at a climate {@code cooling} colder than the one given.
     *
     *  Cold is necessary and not sufficient: a cold desert grows no glacier, which is why the driest polar ground on
     *  Earth is bare rock. {@link #carve} reads this at cooling 0, which is the present ice; R391 reads it at
     *  {@link #MAXIMUM_COOLING}, which is the ice that has gone. One recipe, so the two cannot drift apart. */
    public static double accumulation(double temperature,double moisture,double cooling) {
        double cold=Noise.clamp((FREEZING-(temperature-cooling))/.45,0,1);
        double snow=Noise.clamp((moisture-.18)/.35,0,1);
        return cold*snow;
    }
    /** Accumulation over which a cell is carrying ice rather than a patch of old snow: {@link #carve}'s own bar. */
    public static final double ICE_BAR=.15;
    /** Ice flux below this does nothing: a snow patch is not a glacier. */
    private static final double MINIMUM_FLUX=6;
    /** ...and carving a trough takes considerably more than merely being a glacier.
     *
     *  Separating the two thresholds matters more than it looks. With erosion starting wherever ice existed,
     *  2,144 cells were carving, and each small one left a shallow hollow that the drainage then routed a
     *  channel through — so the lake model recorded a basin and the channel promptly drained it. Empty lake
     *  records went from 31 of 199 to 121 of 307. Requiring a real glacier before allowing it to cut leaves
     *  the troughs where the ice was actually substantial. */
    private static final double CARVING_FLUX=70;
    public record Report(int iceCells,int erodedCells,int moraineCells,double deepestCut,double highestMoraine,
                         double peakFlux,int fluxCells,int termini) {}
    public static Report carve(long seed,PlanetGrid grid,float[] height,float[] temperature,float[] moisture) {
        int count=grid.count,sea=grid.config.seaLevel();
        double cellWidth=grid.config.cellWidth();
        // Where snow accumulates faster than it melts. Cold is necessary but not sufficient: a cold desert
        // grows no glacier, which is why the driest polar ground on Earth is bare rock.
        float[] accumulation=new float[count];int iceCells=0;
        for(int i=0;i<count;i++) {
            if(height[i]<=sea) continue;
            accumulation[i]=(float)accumulation(temperature[i],moisture[i],0);
            if(accumulation[i]>ICE_BAR) iceCells++;
        }
        if(iceCells==0) return new Report(0,0,0,0,0,0,0,0);
        // Ice flows downhill and gathers, exactly as water does, so the flux is an accumulation over the
        // same kind of graph. Highest first means a cell always passes its ice to a neighbour that has not
        // yet been visited, which makes one pass enough and the result independent of iteration order.
        Integer[] order=new Integer[count];
        for(int i=0;i<count;i++) order[i]=i;
        Arrays.sort(order,Comparator.<Integer>comparingDouble(i->height[i]).reversed().thenComparingInt(i->i));
        float[] flux=accumulation.clone(),melt=new float[count];
        int[] downhill=new int[count];Arrays.fill(downhill,-1);
        for(int i:order) {
            if(flux[i]<=0) continue;
            int lowest=-1;double drop=0;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int to=grid.neighbor(i,dx,dz);if(to==i) continue;
                double fall=(height[i]-height[to])/Math.hypot(dx,dz);
                if(fall>drop) {drop=fall;lowest=to;}
            }
            downhill[i]=lowest;
            // ABLATION. Ice passed downhill does not all arrive: a glacier flowing into warmer ground melts,
            // and it is that loss which gives it a terminus. Without this the flux only ever grew, so no
            // cell could be the end of a glacier and no moraine was ever deposited â€” the first version
            // reported 3,136 eroded cells and exactly zero moraines, because a terminus could not exist.
            if(lowest>=0&&height[lowest]>sea) {
                double survival=Noise.clamp((FREEZING+.35-temperature[lowest])/.35,0,1);
                double carried=flux[i]*survival;
                flux[lowest]+=(float)carried;
                // What melted on the way is what gets put down here. Tracked explicitly rather than
                // inferred from a drop in flux: ablation is gradual, spread over the tens of metres of
                // descent that the melting range spans, so there is no single cell where a glacier's flux
                // collapses. Looking for one found 22 candidates on a whole planet and deposited nothing.
                melt[lowest]+=(float)(flux[i]-carried);
            }
        }
        // Erosion in proportion to ice flux and to how steeply the ice is driven, capped so a long glacier
        // does not excavate without limit.
        float[] cut=new float[count];double deepest=0;int eroded=0;
        for(int i=0;i<count;i++) {
            if(flux[i]<CARVING_FLUX||height[i]<=sea) continue;
            int to=downhill[i];
            double slope=to<0?0:Math.max(0,height[i]-height[to])/cellWidth;
            double power=Math.log1p(flux[i]-CARVING_FLUX)*(.25+Math.min(2.2,slope*9));
            cut[i]=(float)Math.min(46,power*3.1);
            if(cut[i]>0) {eroded++;deepest=Math.max(deepest,cut[i]);}
        }
        // The ice follows its routed bed and abrades the walls it reaches. Its width is flux-driven
        // and in metres: the old isotropic neighbour average followed by two more smoothing passes
        // diluted the bed cut and rounded every reach into a bowl several coarse cells across.
        float[] widened=GlacialScour.spread(grid,height,cut,flux,downhill,sea);
        // Terminal moraines: the debris a glacier has been carrying is dropped where it stops. The terminus
        // is where ice flux dies out, so the ridge is placed by the same flux field that did the cutting.
        int moraineCells=0;double highest=0,peakFlux=0;int fluxCells=0,termini=0;
        for(int i=0;i<count;i++) {peakFlux=Math.max(peakFlux,flux[i]);if(flux[i]>=MINIMUM_FLUX) fluxCells++;}
        float[] moraine=new float[count];
        for(int i=0;i<count;i++) {
            if(height[i]<=sea||melt[i]<MINIMUM_FLUX*.5) continue;
            termini++;
            moraine[i]=(float)Math.min(24,Math.log1p(melt[i])*3.4);
            if(moraine[i]>0) {moraineCells++;highest=Math.max(highest,moraine[i]);}
        }
        // The scour was smoothed along routed ice, before its lateral transfer. Moraines retain their
        // broader depositional smoothing; shallow bed dimples are still filled below before water routes.
        smooth(grid,moraine,2);
        for(int i=0;i<count;i++) {
            if(widened[i]<=0&&moraine[i]<=0) continue;
            height[i]=(float)Noise.clamp(height[i]-widened[i]+moraine[i],
                    PlanetModel.MIN_TERRAIN_Y,PlanetModel.MAX_TERRAIN_Y);
        }
        fillShallowHollows(grid,height,sea);
        return new Report(iceCells,eroded,moraineCells,deepest,highest,peakFlux,fluxCells,termini);
    }
    /** Raises any depression too shallow to hold a block of water up to its own spill level.
     *
     *  Glacial erosion varies from cell to cell, so it leaves the bed dimpled with hollows a few tens of
     *  centimetres deep. Each one is a closed basin as far as the routing is concerned, so the lake model
     *  records a lake for it — a lake whose surface, rounded down to a whole block, lands at or below its
     *  own floor and therefore holds nothing. That is where the empty records came from, and filling the
     *  hollows is the right place to fix it: the records are load-bearing and must not be deleted, and a
     *  dimple that cannot hold water was never a basin in the first place.
     *
     *  The depth limit is deliberately under one block. Anything deeper is a real hollow — a tarn, a kettle,
     *  a rock basin — and is left exactly as the ice cut it. */
    private static void fillShallowHollows(PlanetGrid grid,float[] height,int sea) {
        float[] even=new float[grid.count];Arrays.fill(even,.5f);
        var routes=new Drainage(grid,height,even,sea);
        for(int i=0;i<grid.count;i++) {
            if(height[i]<=sea) continue;
            double depth=routes.spill(i)-height[i];
            if(depth>0&&depth<.98) height[i]=(float)routes.spill(i);
        }
    }
    /** Averages a field with its eight neighbours, in place, keeping zero where nothing was written. */
    private static void smooth(PlanetGrid grid,float[] field,int passes) {
        float[] scratch=new float[field.length];
        for(int pass=0;pass<passes;pass++) {
            for(int i=0;i<field.length;i++) {
                double sum=field[i],weight=1;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    int at=grid.neighbor(i,dx,dz);if(at==i) continue;
                    double share=1/Math.hypot(dx,dz);
                    sum+=field[at]*share;weight+=share;
                }
                scratch[i]=(float)(sum/weight);
            }
            System.arraycopy(scratch,0,field,0,field.length);
        }
    }
}
