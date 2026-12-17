package org.realisticworldgen.planet;

import java.util.*;

/**
 * Immutable surface catchments for cave-river storm accounting.
 *
 * <p>The authority is an actual routed reach's {@code headCell}.  A contributing cell is a land cell whose
 * {@link Drainage#downstream(int)} chain reaches that head without crossing a closed drainage cell.  This is exactly the
 * routing convention used by {@link SurfaceRunoff}.  Areas are generator block-space square metres: one horizontal block is
 * one metre and a coarse cell has area {@code cellWidth^2}.  This does not claim equal spherical area on cube faces.</p>
 *
 * <p>A {@link Portfolio} rejects overlapping catchments.  Until a coupled upstream/downstream transfer model exists, refusing
 * overlap is the conservative way to ensure the same rainfall is not spent by two routed reaches.</p>
 */
public final class CaveRiverStormCatchments {
    public static final int MAX_CATCHMENTS=256,MAX_CELLS_PER_CATCHMENT=1<<18,MAX_TOTAL_CELLS=1<<20;
    /** One storm hydrograph identity; successive controls on the same river/head reference this once. */
    public record SourceKey(long riverId,int headCell) {
    }
    public record Catchment(long riverId,long courseId,int headCell,int[] cells,double cellAreaM2,
                            double areaM2,double annualRainM3,double annualRechargeM3,double annualRunoffM3) {
        public Catchment {
            cells=cells.clone();
            if(headCell<0||cells.length==0||!Double.isFinite(cellAreaM2)||!(cellAreaM2>0)
                    ||!Double.isFinite(areaM2)||!(areaM2>0))throw new IllegalArgumentException("empty catchment");
            boolean hasHead=false;
            for(int i=0;i<cells.length;i++) {
                if(cells[i]<0)throw new IllegalArgumentException("negative catchment cell");
                if(i>0&&cells[i]<=cells[i-1])throw new IllegalArgumentException("catchment cells must be sorted and unique");
                hasHead|=cells[i]==headCell;
            }
            if(!hasHead)throw new IllegalArgumentException("catchment omits its head cell");
            if(Math.abs(areaM2-cellAreaM2*cells.length)>Math.max(1e-8,areaM2*1e-12))
                throw new IllegalArgumentException("catchment area differs from its cells");
            if(!finiteNonnegative(annualRainM3)||!finiteNonnegative(annualRechargeM3)||!finiteNonnegative(annualRunoffM3))
                throw new IllegalArgumentException("invalid annual water volume");
        }
        @Override public int[] cells(){return cells.clone();}
        boolean contains(int cell){return Arrays.binarySearch(cells,cell)>=0;}
    }

    public record Portfolio(List<Catchment> catchments) {
        public Portfolio {
            catchments=List.copyOf(catchments);
            if(catchments.size()>MAX_CATCHMENTS)throw new IllegalArgumentException("too many catchments");
            var owner=new HashMap<Integer,SourceKey>();var sources=new HashSet<SourceKey>();
            int total=0;
            for(var catchment:catchments) {
                var source=new SourceKey(catchment.riverId,catchment.headCell);
                if(!sources.add(source))throw new IllegalArgumentException("duplicate storm source "+source+"; downstream controls must share one hydrograph");
                for(int cell:catchment.cells) {
                    if(++total>MAX_TOTAL_CELLS)throw new IllegalArgumentException("catchment portfolio exceeds cell limit");
                    var prior=owner.putIfAbsent(cell,source);
                    if(prior!=null)throw new IllegalArgumentException("overlapping catchments: cell "+cell+" funds "+prior+" and "+source);
                }
            }
        }
    }

    private CaveRiverStormCatchments() {
    }

    /** One immutable reverse graph and one synchronized reusable traversal workspace per model. */
    private static final class Index {
        final int[] offset,children,queue,mark;
        int generation=1;
        Index(PlanetModel model) {
            int n=model.grid.count;int[] count=new int[n];
            for(int cell=0;cell<n;cell++) {
                int to=model.drainage.downstream(cell);
                if(to>=0&&!model.drainage.closed(cell))count[to]++;
            }
            offset=new int[n+1];
            for(int cell=0;cell<n;cell++)offset[cell+1]=offset[cell]+count[cell];
            children=new int[offset[n]];int[] cursor=offset.clone();
            for(int cell=0;cell<n;cell++) {
                int to=model.drainage.downstream(cell);
                if(to>=0&&!model.drainage.closed(cell))children[cursor[to]++]=cell;
            }
            queue=new int[Math.min(n,MAX_CELLS_PER_CATCHMENT+1)];mark=new int[n];
        }
        synchronized int[] upstream(int head) {
            if(++generation==0) {Arrays.fill(mark,0);generation=1;}
            int size=0,at=0;queue[size++]=head;mark[head]=generation;
            while(at<size) {
                int parent=queue[at++];
                for(int i=offset[parent];i<offset[parent+1];i++) {
                    int child=children[i];
                    if(mark[child]==generation)continue;
                    if(size==MAX_CELLS_PER_CATCHMENT)throw new IllegalArgumentException("catchment exceeds cell limit");
                    mark[child]=generation;queue[size++]=child;
                }
            }
            int[] result=Arrays.copyOf(queue,size);Arrays.sort(result);return result;
        }
    }

    private static Index index(PlanetModel model) {
        var held=model.derived(Index.class);
        return held!=null?held:model.derive(Index.class,new Index(model));
    }

    public static Catchment forReach(PlanetModel model,CaveRiverRoutedReaches.Evidence evidence) {
        Objects.requireNonNull(evidence,"evidence");
        if(evidence.headCell()!=evidence.routing().headCell())throw new IllegalArgumentException("reach head provenance differs");
        return forHead(model,evidence.riverId(),evidence.courseId(),evidence.headCell());
    }

    public static Catchment forHead(PlanetModel model,long riverId,long courseId,int headCell) {
        Objects.requireNonNull(model,"model");
        int n=model.grid.count;
        if(headCell<0||headCell>=n||!SolubleBeds.of(model).land(headCell)||model.drainage.closed(headCell))
            throw new IllegalArgumentException("head is not an open land drainage cell");
        int[] cells=index(model).upstream(headCell);int size=cells.length;

        double width=model.config.cellWidth(),cellArea=width*width,area=cellArea*size;
        if(!Double.isFinite(cellArea)||!Double.isFinite(area))throw new IllegalStateException("catchment area overflows");
        var table=WaterTable.of(model);double rain=0,recharge=0,localRunoff=0;
        for(int cell:cells) {
            double p=WaterTable.rain(model.moisture(cell));
            double pet=WaterTable.potentialEvaporation(model.temperature(cell));
            double evaporated=p<=0?0:p*pet/Math.sqrt(p*p+pet*pet);
            rain+=p*.001*cellArea;
            recharge+=table.recharge(cell)*.001*cellArea;
            localRunoff+=Math.max(0,p-evaporated-table.recharge(cell))*.001*cellArea;
        }
        double routed=SurfaceRunoff.of(model).flowM3PerYear(headCell);
        double tolerance=Math.max(1e-6,Math.abs(routed)*1e-10);
        if(Math.abs(localRunoff-routed)>tolerance)
            throw new IllegalStateException("catchment does not reproduce routed runoff: local="+localRunoff+" routed="+routed);
        // Annual recharge is deep-groundwater loss metadata.  It is never added to an event's cave inflow.
        return new Catchment(riverId,courseId,headCell,cells,cellArea,area,rain,recharge,routed);
    }

    private static boolean finiteNonnegative(double value){return Double.isFinite(value)&&value>=0;}
}
